package com.sqltip.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.sqltip.app.content.CourseUnit
import com.sqltip.app.content.Exam
import com.sqltip.app.content.Exercise
import com.sqltip.app.content.ExerciseType
import com.sqltip.app.data.FirebaseBackend
import com.sqltip.app.data.PreferencesStore
import com.sqltip.app.data.loadContent
import com.sqltip.app.engine.Code
import com.sqltip.app.engine.Database
import com.sqltip.app.engine.ErrorExplainer
import com.sqltip.app.engine.Grade
import com.sqltip.app.engine.Grader
import com.sqltip.app.engine.QueryResult
import com.sqltip.app.engine.Sql
import com.sqltip.app.engine.SqlTimeout
import com.sqltip.app.progress.Answer
import com.sqltip.app.progress.ExamResult
import com.sqltip.app.progress.ExamScoring
import com.sqltip.app.progress.ExamSession
import com.sqltip.app.progress.ProgressRepository
import com.sqltip.app.progress.Rules
import com.sqltip.app.progress.StoredProgressRepository
import com.sqltip.app.sync.AccountException
import com.sqltip.app.sync.AuthError
import com.sqltip.app.sync.AuthGateway
import com.sqltip.app.sync.SyncEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

data class SandboxOutput(val message: String, val result: QueryResult? = null, val failed: Boolean = false)

private const val RESET_SENT = "If an account exists for that address, a reset email is on its way."

class AppViewModel(application: Application, private val saved: SavedStateHandle) : AndroidViewModel(application) {
    val content = loadContent(application)
    val repository: ProgressRepository = StoredProgressRepository(PreferencesStore(application))
    private val grader = Grader(content.datasets)
    private val firebase = runCatching { FirebaseBackend.create(application) }.getOrNull()
    /** Null if Firebase could not start; the app then works for guests only. */
    val sync: SyncEngine? = firebase?.let { SyncEngine(repository, it.auth, it.cloud, viewModelScope, ::forgetLocalState) }
    private val auth = firebase?.auth
    var accountBusy by mutableStateOf(false)
        private set
    var accountMessage by mutableStateOf<String?>(null)
    /** Whether [accountMessage] is good news, so that it is not shown as an error. */
    val accountSucceeded get() = accountMessage == RESET_SENT

    /** Back stack of routes such as "home", "unit/u01" or "exam/bronze". */
    var stack by mutableStateOf(saved.get<ArrayList<String>>("stack")?.toList() ?: listOf("home"))
        private set
    val route: String get() = stack.last()

    var session by mutableStateOf(repository.examSession)
        private set
    var result by mutableStateOf(repository.lastResult)
        private set
    var busy by mutableStateOf(false)
        private set
    var track by mutableStateOf(repository.track)
        private set
    val feedback = mutableStateMapOf<String, Grade>()
    /** What was checked last, for the answer sheet. */
    val submitted = mutableStateMapOf<String, Answer>()
    var sandbox by mutableStateOf<SandboxOutput?>(null)
        private set
    /** Wrong checks per exercise screen, to decide when to offer the solution. */
    val failures = mutableStateMapOf<String, Int>()
    /** XP earned by the last check of each exercise screen, and right answers in a row in this lesson. Shown, never stored. */
    val gained = mutableStateMapOf<String, Int>()
    var combo by mutableIntStateOf(0)
        private set
    private val combed = mutableSetOf<String>()
    private val revealedInReview = mutableSetOf<String>()
    /** By exercise id: the new round of a finished level. Saved with the screen, never synced. */
    val attempts = mutableStateMapOf<String, Rules.Attempt>().apply {
        saved.get<HashMap<String, Rules.Attempt>>("attempts")?.let(::putAll)
    }

    init {
        sync?.start()
        // An exam that was running when the app was closed comes straight back.
        session?.let { s ->
            if (route != "exam/${s.examId}") navigate(listOf("home", "exam/${s.examId}"))
        }
    }

    private fun navigate(value: List<String>) {
        stack = value
        saved["stack"] = ArrayList(value)
    }

    fun open(route: String) {
        // A review must be answered from memory, not from last time's text.
        if (route.startsWith("review/")) {
            clearDrafts("review:")
            revealedInReview.clear()
            feedback.keys.removeAll { it.startsWith("review:") }
            failures.keys.removeAll { it.startsWith("review:") }
        }
        if (route.startsWith("unit/")) content.unit(route.substringAfter('/'))?.let(::newRound)
        resetCombo()
        navigate(stack + route)
    }

    /** A finished level starts again with empty answers; an unfinished one carries on where it was. */
    private fun newRound(unit: CourseUnit) {
        val replay = Rules.complete(repository.progress.value, unit)
        for (id in unit.exercises.map { it.id }) {
            if (replay) {
                val key = "unit:$id"
                clearDrafts(key)
                feedback.remove(key)
                submitted.remove(key)
                failures.remove(key)
                gained.remove(key)
                attempts[id] = Rules.Attempt()
            } else attempts.remove(id)
        }
        saveAttempts()
    }

    private fun saveAttempts() {
        saved["attempts"] = HashMap(attempts)
    }

    private fun forgetAttempts() {
        attempts.clear()
        saveAttempts()
    }

    /** Does nothing outside a new round, or once the exercise is solved in it. */
    private fun attempt(id: String, change: (Rules.Attempt) -> Rules.Attempt) {
        val old = attempts[id] ?: return
        if (old.solved) return
        attempts[id] = change(old)
        saveAttempts()
    }
    fun replace(route: String) {
        resetCombo()
        feedback.clear()
        navigate(stack.dropLast(1) + route)
    }

    /** Learn is the root; the other tabs sit on top of it, so Back returns to Learn. */
    fun tab(route: String) {
        feedback.clear()
        navigate(if (route == "home") listOf("home") else listOf("home", route))
    }

    private fun resetCombo() {
        combo = 0
        combed.clear()
    }
    fun back() {
        if (stack.size > 1) {
            feedback.clear()
            navigate(stack.dropLast(1))
        }
    }

    fun home() {
        feedback.clear()
        navigate(listOf("home"))
    }

    fun chooseTrack(value: String) {
        track = value
        repository.track = value
    }

    fun today(): Long = LocalDate.now().toEpochDay()
    private fun now() = System.currentTimeMillis()

    /** The bounds of the local day in epoch milliseconds: start included, end not. */
    fun dayBounds(): Pair<Long, Long> {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.now()
        return day.atStartOfDay(zone).toInstant().toEpochMilli() to day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun draft(key: String): String? = saved["draft:$key"]
    fun setDraft(key: String, value: String) {
        saved["draft:$key"] = value
    }

    private fun clearDrafts(prefix: String) {
        saved.keys().filter { it.startsWith("draft:$prefix") }.forEach { saved.remove<String>(it) }
    }

    fun submit(key: String, exercise: Exercise, answer: Answer, review: Boolean, graded: (Grade) -> Unit = {}) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val grade = withContext(Dispatchers.Default) { grade(exercise, answer) }
            submitted[key] = answer
            feedback[key] = grade
            val before = Rules.xp(repository.progress.value)
            if (!grade.unanswered) {
                if (!grade.correct) resetCombo() else if (combed.add(key)) combo++
                if (!grade.correct) failures[key] = (failures[key] ?: 0) + 1
                val round = if (review) null else attempts[exercise.id]?.takeUnless { it.solved }
                repository.update { p ->
                    when {
                        grade.correct && review && key in revealedInReview -> p
                        !grade.correct -> Rules.recordWrong(p, exercise.id, now(), today())
                        review -> Rules.recordReviewCorrect(p, exercise, now(), today())
                        round != null -> Rules.recordReplay(p, exercise, round, now(), today())
                        else -> Rules.recordSolved(p, exercise, now(), today())
                    }
                }
                if (!review) attempt(exercise.id) { if (grade.correct) it.copy(solved = true) else it.copy(wrong = it.wrong + 1) }
            }
            gained[key] = Rules.xp(repository.progress.value) - before
            graded(grade)
            busy = false
        }
    }

    /** Grades without recording anything. */
    fun grade(exercise: Exercise, answer: Answer): Grade = safely {
        when (exercise.type) {
            ExerciseType.choice -> grader.gradeChoice(exercise, answer.choice)
            ExerciseType.blank -> grader.gradeBlanks(exercise, answer.blanks)
            else -> grader.grade(exercise, answer.text)
        }
    }

    /** What the solution returns on the sample data. */
    fun expectedResult(exercise: Exercise): QueryResult? = try {
        if (exercise.type == ExerciseType.dax) grader.grade(exercise, exercise.solution).actual else Database(content.dataset(exercise.dataset)).use { it.run(exercise.solution) }
    } catch (e: Exception) {
        null
    }

    fun revealed(key: String) = key in revealedInReview

    /** A grading bug must show up as a message, never as a crash. */
    private fun safely(block: () -> Grade): Grade = try {
        block()
    } catch (e: Exception) {
        Grade(Code.SQL_ERROR, "That query could not be checked: ${e.message}")
    }

    fun useHint(id: String) = repository.update {
        attempt(id) { a -> a.copy(hint = true) }
        if (id in it.solved) it else Rules.recordHint(it, id, now())
    }

    fun reveal(id: String) = repository.update {
        attempt(id) { a -> a.copy(revealed = true) }
        if (id in it.solved) it else Rules.recordReveal(it, id, now())
    }

    /** After the solution was shown, a review answer no longer counts. */
    fun revealInReview(key: String) {
        revealedInReview.add(key)
    }

    fun startExam(exam: Exam) {
        clearDrafts("exam:")
        updateSession(ExamSession.start(exam, now()))
    }

    fun updateSession(value: ExamSession?) {
        session = value
        repository.examSession = value
    }

    fun answer(id: String, answer: Answer) {
        val s = session ?: return
        if (!busy) updateSession(s.copy(answers = s.answers + (id to answer)))
    }

    fun leaveExam() {
        updateSession(null)
        clearDrafts("exam:")
        back()
    }

    fun submitExam(timedOut: Boolean) {
        val s = session ?: return
        val exam = content.exam(s.examId) ?: return updateSession(null)
        if (busy) return
        busy = true
        viewModelScope.launch {
            val graded = withContext(Dispatchers.Default) { ExamScoring.grade(exam, s, grader, timedOut) }
            repository.update { start ->
                var p = Rules.recordExam(start, exam, graded.percent, now(), today())
                graded.questions.filterNot { it.correct }.forEach { p = Rules.recordWrong(p, it.id, now(), today()) }
                p
            }
            repository.lastResult = graded
            result = graded
            updateSession(null)
            clearDrafts("exam:")
            replace("result")
            busy = false
        }
    }

    fun runSandbox(sql: String) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            sandbox = withContext(Dispatchers.Default) { execute(sql) }
            busy = false
        }
    }

    private fun execute(sql: String): SandboxOutput {
        val statements = Sql.split(sql)
        if (statements.isEmpty()) return SandboxOutput("Write a query first.", failed = true)
        return try {
            Database(content.dataset("shop")).use { db ->
                val tables = db.tableNames().associateWith(db::columns)
                var last: QueryResult? = null
                for (s in statements) {
                    try {
                        last = db.run(s)
                    } catch (e: java.sql.SQLException) {
                        return SandboxOutput(ErrorExplainer.explain(e.message.orEmpty(), s, tables).message, failed = true)
                    }
                }
                val r = last
                when {
                    r == null -> SandboxOutput("Done. ${statements.size} statement(s) ran.")
                    r.truncated -> SandboxOutput("Showing the first ${r.rows.size} rows.", r)
                    else -> SandboxOutput("${r.rows.size} row(s).", r)
                }
            }
        } catch (e: SqlTimeout) {
            SandboxOutput("Stopped: the query ran longer than ${Database.TIMEOUT_MS / 1000.0} seconds.", failed = true)
        } catch (e: Exception) {
            SandboxOutput("Could not run this: ${e.message}", failed = true)
        }
    }

    /** Runs an account action, showing its error or [success] message. */
    private fun account(success: String? = null, done: () -> Unit = {}, block: suspend (AuthGateway, SyncEngine) -> Unit) {
        val gateway = auth ?: return
        val engine = sync ?: return
        if (accountBusy) return
        accountBusy = true
        accountMessage = null
        viewModelScope.launch {
            try {
                block(gateway, engine)
                // Closing a dialog clears the message, so it is set afterwards.
                done()
                accountMessage = success
            } catch (e: AccountException) {
                accountMessage = e.message
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                accountMessage = AuthError.UNKNOWN.message
            } finally {
                accountBusy = false
            }
        }
    }

    fun signIn(email: String, password: String, create: Boolean, done: () -> Unit) {
        if (email.isBlank() || password.isEmpty()) {
            accountMessage = "Enter your email and password."
            return
        }
        account(done = done) { a, _ -> if (create) a.signUp(email.trim(), password) else a.signIn(email.trim(), password) }
    }

    fun signInWithGoogle(token: suspend () -> String, done: () -> Unit) =
        account(done = done) { a, _ -> a.signInWithGoogle(token()) }

    fun resetPassword(email: String) {
        if (email.isBlank()) {
            accountMessage = "Enter your email address first."
            return
        }
        account(RESET_SENT) { a, _ -> a.sendPasswordReset(email.trim()) }
    }

    fun syncNow() = account { _, engine -> engine.sync() }

    /** [unsynced] is called instead of signing out when some progress has not reached the account. */
    fun signOut(force: Boolean, unsynced: () -> Unit) = account { _, engine -> if (!engine.signOut(force)) unsynced() }

    fun removeAccountData() {
        sync?.removeLocal()
        accountMessage = null
    }

    fun deleteAccount(password: String?, googleToken: (suspend () -> String)?, done: () -> Unit) =
        account("Your account and its cloud data were deleted.", done) { _, engine ->
            engine.deleteAccount(password, googleToken?.invoke())
        }

    private fun forgetLocalState() {
        session = null
        result = null
        sandbox = null
        failures.clear()
        gained.clear()
        resetCombo()
        feedback.clear()
        revealedInReview.clear()
        forgetAttempts()
        clearDrafts("")
        // Stay where the account is managed, but forget everything else behind it.
        val kept = stack.filter { it == "profile" || it.startsWith("login") }
        navigate(listOf("home") + if (route == kept.lastOrNull()) kept else emptyList())
    }

    fun resetProgress() {
        repository.reset(now())
        session = null
        result = null
        sandbox = null
        failures.clear()
        gained.clear()
        resetCombo()
        forgetAttempts()
        clearDrafts("")
        home()
    }
}
