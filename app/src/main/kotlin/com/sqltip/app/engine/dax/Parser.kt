package com.sqltip.app.engine.dax

import com.sqltip.app.engine.Code

sealed class Node {
    data class Num(val value: Double) : Node()
    data class Text(val value: String) : Node()
    data class Bool(val value: Boolean) : Node()
    /** Table[name]: a column, or a measure written with its table. */
    data class Column(val table: String, val name: String) : Node()
    /** [name]: a measure, or a column of the current row. */
    data class Name(val name: String) : Node()
    /** A bare word: a table or a variable. */
    data class Ref(val name: String) : Node()
    data class Call(val fn: String, val args: List<Node?>) : Node()
    data class Binary(val op: String, val left: Node, val right: Node) : Node()
    data class Unary(val op: String, val value: Node) : Node()
    /** [list] for `{ ... }`, otherwise [table]. */
    data class In(val value: Node, val list: List<Node>?, val table: Node?) : Node()
    data class Vars(val vars: List<Pair<String, Node>>, val body: Node) : Node()
}

data class Measure(val name: String, val body: Node)

object DaxParser {
    const val MAX_LENGTH = 4000
    private const val MAX_DEPTH = 40
    private const val MAX_TOKENS = 800
    private val comparisons = setOf("=", "==", "<>", "<", ">", "<=", ">=")

    private fun syntax(message: String) = DaxError(Code.SYNTAX_ERROR, message)

    /** Reads `Name = expression` or just the expression. */
    fun parse(source: String): Measure {
        if (source.length > MAX_LENGTH) throw unsupported("a measure longer than $MAX_LENGTH characters")
        var tokens = DaxLexer.significant(source)
        if (tokens.size > MAX_TOKENS) throw unsupported("a measure this long")
        val first = tokens.firstOrNull()?.text?.uppercase()
        if (first == "SELECT" || first == "WITH") throw syntax("That is SQL. A DAX measure is an expression such as `SUM(Sales[Amount])`, not a query.")
        if (first == "EVALUATE" || first == "DEFINE") throw unsupported("`$first` queries: write just the measure")
        if (first == "=") throw syntax("Write a name before `=`, as in `Total = SUM(Sales[Amount])`, or leave the `=` out.")
        if (tokens.any { it.text == ";" }) throw syntax("Separate arguments with a comma `,`, not a semicolon `;`.")

        // The name, if there is one: whatever stands before the first "=" outside brackets, if it looks like a name.
        var name = ""
        val equals = tokens.indexOfFirst { it.text == "=" || it.text == ":=" || it.text == "(" || it.text == "{" }
        if (equals > 0 && (tokens[equals].text == "=" || tokens[equals].text == ":=")) {
            val head = tokens.subList(0, equals)
            val plain = head.all { it.kind == DaxKind.WORD || it.kind == DaxKind.NUMBER || it.text in listOf("%", "-", ".", "&", "/") }
            if (head.size == 1 && head[0].kind == DaxKind.BRACKET) throw syntax("Write the measure name without square brackets before `=`.")
            if (plain && head[0].kind == DaxKind.WORD && head[0].text.uppercase() !in listOf("VAR", "NOT", "TRUE", "FALSE", "RETURN")) {
                name = source.substring(head[0].start, tokens[equals].start).trim()
                tokens = tokens.subList(equals + 1, tokens.size)
                if (tokens.isEmpty()) throw syntax("Nothing follows `=`. Write the expression after it.")
                if (tokens[0].text == "=") throw syntax("One `=` is enough after the measure name.")
            }
        }
        checkBrackets(tokens)
        if (tokens.isEmpty()) throw syntax("Write the measure first.")
        return Measure(name, Reader(tokens, name).read())
    }

    private fun checkBrackets(tokens: List<DaxToken>) {
        var open = 0
        for (t in tokens) {
            if (t.text == "(") open++
            else if (t.text == ")" && --open < 0) throw syntax("There is a `)` without a matching `(`.")
        }
        if (open > 0) throw syntax(if (open == 1) "A closing parenthesis `)` is missing." else "$open closing parentheses `)` are missing.")
    }

    private class Reader(private val tokens: List<DaxToken>, private val name: String) {
        private var at = 0
        private var depth = 0

        private fun peek() = tokens.getOrNull(at)
        private fun isWord(text: String) = tokens.getOrNull(at)?.text?.uppercase() == text
        private fun take() = tokens.getOrNull(at++)
        private fun expect(text: String, message: String) {
            if (!isWord(text)) throw syntax(message)
            at++
        }

        private fun deeper() {
            if (++depth > MAX_DEPTH) throw unsupported("nesting this deep")
        }

        fun read(): Node {
            val body = expression()
            val rest = peek() ?: return body
            infix()
            val word = rest.text.uppercase()
            if (word in listOf("FROM", "WHERE", "GROUP", "AS")) throw syntax("`$word` is SQL. In DAX, filter with `CALCULATE` or `FILTER`.")
            if (name.isEmpty() && body is Node.Ref && (rest.kind == DaxKind.WORD || rest.text == "(")) throw syntax("Is `=` missing after the measure name?")
            if (rest.text == ":") throw syntax("Write `=` after the measure name, not `:`.")
            throw syntax("`${rest.text}` is not expected here. Is an operator, a comma or a parenthesis missing?")
        }

        /** AND and OR between two conditions are not DAX operators. */
        private fun infix() {
            val word = peek()?.text?.uppercase()
            if (word == "AND" || word == "OR") throw syntax("Between two conditions, write `${if (word == "AND") "&&" else "||"}` instead of `$word`.")
        }

        private fun expression(): Node {
            deeper()
            val node = if (isWord("VAR")) variables() else or()
            depth--
            return node
        }

        private fun variables(): Node {
            val vars = mutableListOf<Pair<String, Node>>()
            while (isWord("VAR")) {
                take()
                val id = take()
                if (id == null || id.kind != DaxKind.WORD) throw syntax("A variable name must follow `VAR`.")
                if (id.text.uppercase() in listOf("VAR", "RETURN")) throw syntax("`${id.text}` cannot be a variable name.")
                expect("=", "Write `=` after `VAR ${id.text}`.")
                vars.add(id.text.lowercase() to or())
            }
            expect("RETURN", "After the variables, write `RETURN` and the result.")
            return Node.Vars(vars, expression())
        }

        private fun chain(ops: List<String>, next: () -> Node): Node {
            var left = next()
            var count = 0
            while (peek()?.text in ops) {
                val op = take()!!.text
                if (++count > 200) throw unsupported("an expression this long")
                left = Node.Binary(op, left, next())
            }
            return left
        }

        private fun or(): Node = chain(listOf("||")) { and() }
        private fun and(): Node = chain(listOf("&&")) { not() }

        private fun not(): Node {
            if (isWord("NOT") && tokens.getOrNull(at + 1)?.text != "(") {
                take()
                deeper()
                val grouped = isWord("(")
                val value = not()
                depth--
                if (!grouped && value is Node.Binary && value.op in comparisons) throw unsupported("`NOT` before a comparison without parentheses; write `NOT (a = b)`")
                return Node.Unary("NOT", value)
            }
            return comparison()
        }

        private fun comparison(): Node {
            val left = sum()
            val t = peek() ?: return left
            if (t.text == "!=") throw syntax("DAX writes \"not equal\" as `<>`.")
            if (t.text in comparisons) {
                take()
                val node = Node.Binary(t.text, left, sum())
                if (peek()?.text in comparisons) throw unsupported("two comparisons in a row without parentheses")
                return node
            }
            if (t.text.uppercase() == "IN") {
                take()
                if (!isWord("{")) return Node.In(left, null, sum())
                take()
                val list = mutableListOf(expression())
                while (isWord(",")) {
                    take()
                    list.add(expression())
                }
                expect("}", "A closing brace `}` is missing after the list.")
                return Node.In(left, list, null)
            }
            return left
        }

        private fun sum(): Node {
            val node = chain(listOf("+", "-")) { product() }
            if (isWord("&")) throw unsupported("joining text with `&`")
            return node
        }

        private fun product(): Node = chain(listOf("*", "/")) { unary() }

        private fun unary(): Node {
            if (isWord("-") || isWord("+")) {
                val op = take()!!.text
                deeper()
                val value = unary()
                depth--
                return if (op == "-") Node.Unary(op, value) else value
            }
            return chain(listOf("^")) { primary() }
        }

        private fun primary(): Node {
            val t = take() ?: throw syntax("The expression stops too early: something is missing at the end.")
            if (t.kind == DaxKind.NUMBER) return Node.Num(t.text.toDoubleOrNull() ?: throw syntax("`${t.text}` is not a number."))
            if (t.kind == DaxKind.STRING) return Node.Text(t.value)
            if (t.kind == DaxKind.BRACKET) return Node.Name(t.value)
            if (t.kind == DaxKind.TABLE) {
                return if (peek()?.kind == DaxKind.BRACKET) Node.Column(t.value, take()!!.value) else Node.Ref(t.value)
            }
            if (t.text == "(") {
                val node = expression()
                expect(")", "A closing parenthesis `)` is missing.")
                return node
            }
            if (t.text == "{") throw unsupported("a table written with `{ }` outside `IN`")
            if (t.kind == DaxKind.WORD) {
                val upper = t.text.uppercase()
                if (isWord("(")) {
                    take()
                    val args = mutableListOf<Node?>()
                    if (!isWord(")")) {
                        while (true) {
                            args.add(if (isWord(",") || isWord(")")) null else expression())
                            if (args.size > 60) throw unsupported("this many arguments")
                            if (!isWord(",")) break
                            take()
                        }
                    }
                    infix()
                    expect(")", peek()?.let { "A comma or `)` is missing before `${it.text}`." } ?: "A closing parenthesis `)` is missing.")
                    return Node.Call(upper, args)
                }
                if (peek()?.kind == DaxKind.BRACKET) return Node.Column(t.value, take()!!.value)
                if (upper == "TRUE" || upper == "FALSE") return Node.Bool(upper == "TRUE")
                if (upper == "RETURN") throw syntax("`RETURN` needs at least one `VAR` before it.")
                if (peek()?.text == ".") throw syntax("Write a column as `Table[Column]`, not with a dot.")
                return Node.Ref(t.text)
            }
            throw syntax("`${t.text}` is not expected here.")
        }
    }
}
