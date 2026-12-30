package com.example.chessanalyzer

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.io.BufferedReader
import java.util.concurrent.Executors
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

const val START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

/** Talks UCI to Stockfish. Stockfish also handles the chess rules. */
class Engine(private val path: String) {
    private var process: Process? = null
    private lateinit var reader: BufferedReader

    private fun send(cmd: String) {
        val out = process!!.outputStream
        out.write((cmd + "\n").toByteArray())
        out.flush()
    }

    private fun readUntil(prefix: String): List<String> {
        val lines = mutableListOf<String>()
        while (true) {
            val line = reader.readLine() ?: throw IllegalStateException("Engine stopped")
            lines.add(line)
            if (line.startsWith(prefix)) return lines
        }
    }

    private fun ensure() {
        if (process?.isAlive == true) return
        process = ProcessBuilder(path).redirectErrorStream(true).start()
        reader = process!!.inputStream.bufferedReader()
        send("uci")
        readUntil("uciok")
    }

    /** Returns the new FEN, whether the side to move is in check, and legal moves. */
    fun load(fen: String, move: String? = null): Triple<String, Boolean, List<String>> {
        ensure()
        send("position fen $fen" + if (move != null) " moves $move" else "")
        send("d")
        val info = readUntil("Checkers:")
        val newFen = info.first { it.startsWith("Fen: ") }.removePrefix("Fen: ")
        val check = info.last().removePrefix("Checkers:").isNotBlank()
        send("position fen $newFen")
        send("go perft 1")
        val regex = Regex("^([a-h][1-8][a-h][1-8][qrbn]?): \\d+")
        val moves = readUntil("Nodes searched").mapNotNull { regex.find(it)?.groupValues?.get(1) }
        return Triple(newFen, check, moves)
    }

    /** Best move and score from the side to move's point of view. */
    fun best(fen: String): Pair<String, String> {
        ensure()
        send("position fen $fen")
        send("go movetime 1500")
        val lines = readUntil("bestmove")
        val score = lines.lastOrNull { " score " in it }
            ?.substringAfter(" score ")?.split(" ")?.take(2)?.joinToString(" ") ?: ""
        return lines.last().split(" ")[1] to score
    }

    fun close() {
        process?.destroy()
    }
}

class BoardView(context: Context, private val onTap: (Int) -> Unit) : View(context) {
    var board = CharArray(64) { ' ' } // index 0 = a8, 63 = h1
    var flipped = false
    var selected = -1
    var arrow: String? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    override fun onMeasure(w: Int, h: Int) {
        val size = MeasureSpec.getSize(w)
        setMeasuredDimension(size, size)
    }

    private fun view(i: Int) = if (flipped) 63 - i else i

    override fun onDraw(canvas: Canvas) {
        val s = width / 8f
        for (i in 0 until 64) {
            val v = view(i)
            val x = (v % 8) * s
            val y = (v / 8) * s
            paint.style = Paint.Style.FILL
            paint.color = when {
                i == selected -> Color.rgb(246, 246, 105)
                (i / 8 + i % 8) % 2 == 0 -> Color.rgb(238, 238, 210)
                else -> Color.rgb(118, 150, 86)
            }
            canvas.drawRect(x, y, x + s, y + s, paint)
            val p = board[i]
            if (p == ' ') continue
            val glyph = "\u265A\u265B\u265C\u265D\u265E\u265F"["kqrbnp".indexOf(p.lowercaseChar())]
            val text = "$glyph\uFE0E"
            paint.textSize = s * 0.82f
            // Outline in the opposite color so pieces show on any square.
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = s * 0.05f
            paint.color = if (p.isUpperCase()) Color.BLACK else Color.WHITE
            canvas.drawText(text, x + s / 2, y + s * 0.8f, paint)
            paint.style = Paint.Style.FILL
            paint.color = if (p.isUpperCase()) Color.WHITE else Color.BLACK
            canvas.drawText(text, x + s / 2, y + s * 0.8f, paint)
        }
        arrow?.let { drawArrow(canvas, square(it.substring(0, 2)), square(it.substring(2, 4)), s) }
    }

    private fun square(name: String) = (8 - (name[1] - '0')) * 8 + (name[0] - 'a')

    private fun drawArrow(canvas: Canvas, from: Int, to: Int, s: Float) {
        val a = view(from)
        val b = view(to)
        val x1 = (a % 8 + 0.5f) * s
        val y1 = (a / 8 + 0.5f) * s
        val x2 = (b % 8 + 0.5f) * s
        val y2 = (b / 8 + 0.5f) * s
        val angle = atan2(y2 - y1, x2 - x1)
        val head = s * 0.45f
        paint.color = Color.argb(200, 230, 120, 20)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s * 0.17f
        canvas.drawLine(x1, y1, x2 - cos(angle) * head * 0.7f, y2 - sin(angle) * head * 0.7f, paint)
        paint.style = Paint.Style.FILL
        val path = Path()
        path.moveTo(x2, y2)
        path.lineTo(x2 - head * cos(angle - 0.55f), y2 - head * sin(angle - 0.55f))
        path.lineTo(x2 - head * cos(angle + 0.55f), y2 - head * sin(angle + 0.55f))
        path.close()
        canvas.drawPath(path, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_UP) return true
        val col = (e.x / (width / 8f)).toInt().coerceIn(0, 7)
        val row = (e.y / (width / 8f)).toInt().coerceIn(0, 7)
        onTap(view(row * 8 + col))
        return true
    }
}

class MainActivity : Activity() {
    private lateinit var engine: Engine
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var board: BoardView
    private lateinit var status: TextView
    private lateinit var fenBox: EditText
    private lateinit var pieces: Spinner
    private lateinit var editButton: Button

    private var fen = START
    private var legal = listOf<String>()
    private val history = mutableListOf<String>()
    private var editing = false
    private var busy = false

    private val palette = listOf("Erase", "K", "Q", "R", "B", "N", "P", "k", "q", "r", "b", "n", "p")

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        engine = Engine(applicationInfo.nativeLibraryDir + "/libstockfish.so")

        board = BoardView(this) { tap(it) }
        status = TextView(this).apply { textSize = 18f; setPadding(16, 16, 16, 16) }
        fenBox = EditText(this).apply { textSize = 13f }
        pieces = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Erase", "White king", "White queen", "White rook", "White bishop",
                    "White knight", "White pawn", "Black king", "Black queen", "Black rook",
                    "Black bishop", "Black knight", "Black pawn")
            )
            visibility = View.GONE
        }
        editButton = button("Edit board") { toggleEdit() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(board)
            addView(status)
            addView(row(button("Best move") { analyze() }, button("Undo") { undo() },
                button("Flip") { board.flipped = !board.flipped; board.invalidate() }))
            addView(row(editButton, button("Switch turn") { switchTurn() },
                button("New game") { if (!editing) open(START) }))
            addView(pieces)
            addView(fenBox)
            addView(button("Load FEN") { if (!editing) open(fenBox.text.toString().trim()) })
        }
        setContentView(ScrollView(this).apply { addView(root) })
        open(START)
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { if (!busy) action() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        views.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
    }

    private fun parse(f: String): CharArray {
        val cells = f.substringBefore(' ').split('/').map { rank ->
            rank.map { if (it.isDigit()) " ".repeat(it - '0') else it.toString() }.joinToString("")
        }
        require(cells.size == 8 && cells.all { it.length == 8 })
        return cells.joinToString("").toCharArray()
    }

    /** Stockfish can crash on impossible positions, so reject them first. */
    private fun valid(f: String): Boolean = runCatching {
        val b = parse(f)
        val turn = f.split(" ")[1]
        b.all { it in " KQRBNPkqrbnp" } &&
            b.count { it == 'K' } == 1 && b.count { it == 'k' } == 1 &&
            (0 until 64).none { b[it].lowercaseChar() == 'p' && (it < 8 || it > 55) } &&
            (turn == "w" || turn == "b")
    }.getOrDefault(false)

    private fun run(job: () -> Unit) {
        busy = true
        worker.execute {
            try {
                job()
            } catch (e: Exception) {
                runOnUiThread { busy = false; status.text = "Engine error: ${e.message}" }
            }
        }
    }

    private fun open(newFen: String, move: String? = null, remember: Boolean = true) {
        if (!valid(newFen)) {
            status.text = "Invalid position: need one king each, no pawns on the end ranks."
            return
        }
        val previous = fen
        run {
            val (result, check, moves) = engine.load(newFen, move)
            runOnUiThread {
                busy = false
                if (remember && result != previous) history.add(previous)
                fen = result
                legal = moves
                board.board = parse(result)
                board.selected = -1
                board.arrow = null
                board.invalidate()
                fenBox.setText(result)
                val side = if (result.split(" ")[1] == "w") "White" else "Black"
                status.text = when {
                    moves.isEmpty() && check -> "Checkmate. $side loses."
                    moves.isEmpty() -> "Stalemate."
                    check -> "$side to move (in check)"
                    else -> "$side to move"
                }
            }
        }
    }

    private fun tap(i: Int) {
        if (busy) return
        if (editing) {
            val p = palette[pieces.selectedItemPosition]
            board.board[i] = if (p == "Erase") ' ' else p[0]
            board.invalidate()
            return
        }
        val from = board.selected
        if (from >= 0) {
            val prefix = name(from) + name(i)
            // Pawns promote to a queen.
            val move = legal.firstOrNull { it == prefix || it == prefix + "q" }
            if (move != null) {
                open(fen, move)
                return
            }
        }
        board.selected = if (legal.any { it.startsWith(name(i)) }) i else -1
        board.invalidate()
    }

    private fun name(i: Int) = "${'a' + i % 8}${8 - i / 8}"

    private fun analyze() {
        if (editing || legal.isEmpty()) return
        status.text = "Thinking..."
        val current = fen
        run {
            val (move, score) = engine.best(current)
            runOnUiThread {
                busy = false
                board.arrow = move
                board.invalidate()
                status.text = "Best: ${move.take(2)} to ${move.substring(2, 4)}   ${describe(score, current)}"
            }
        }
    }

    private fun describe(score: String, f: String): String {
        val parts = score.split(" ")
        val value = parts.getOrNull(1)?.toIntOrNull() ?: return ""
        val white = if (f.split(" ")[1] == "w") value else -value
        return if (parts[0] == "mate") {
            "Mate in ${kotlin.math.abs(white)} for ${if (white > 0) "White" else "Black"}"
        } else {
            "Eval %+.2f (+ favors White)".format(white / 100.0)
        }
    }

    private fun undo() {
        if (editing || history.isEmpty()) return
        open(history.removeAt(history.lastIndex), remember = false)
    }

    private fun switchTurn() {
        val parts = fen.split(" ").toMutableList()
        parts[1] = if (parts[1] == "w") "b" else "w"
        parts[3] = "-"
        if (editing) {
            fen = parts.joinToString(" ")
            status.text = "Editing. ${if (parts[1] == "w") "White" else "Black"} moves first."
        } else {
            open(parts.joinToString(" "))
        }
    }

    private fun toggleEdit() {
        if (!editing) {
            editing = true
            board.arrow = null
            board.selected = -1
            board.invalidate()
            pieces.visibility = View.VISIBLE
            editButton.text = "Done"
            status.text = "Editing. Pick a piece, then tap a square."
            return
        }
        val rows = board.board.toList().chunked(8).joinToString("/") { rank ->
            Regex(" +").replace(rank.joinToString("")) { it.value.length.toString() }
        }
        val edited = "$rows ${fen.split(" ")[1]} - - 0 1"
        if (!valid(edited)) {
            status.text = "Need one king each and no pawns on the end ranks."
            return
        }
        editing = false
        pieces.visibility = View.GONE
        editButton.text = "Edit board"
        open(edited)
    }

    override fun onDestroy() {
        engine.close()
        worker.shutdownNow()
        super.onDestroy()
    }
}
