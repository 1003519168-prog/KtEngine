package com.engine.app

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

data class Rect(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun contains(px: Float, py: Float): Boolean =
        px >= x && px <= x + width && py >= y && py <= y + height
}

class GuiButton(var bounds: Rect, val label: String = "", val onClick: () -> Unit) {
    private var pressed = false
    fun onPointerDown(x: Float, y: Float): Boolean {
        if (bounds.contains(x, y)) { pressed = true; return true }
        return false
    }
    fun onPointerUp(x: Float, y: Float) {
        if (pressed && bounds.contains(x, y)) onClick()
        pressed = false
    }
}

enum class Color { WHITE, BLACK; fun opposite() = if (this == WHITE) BLACK else WHITE }

enum class PieceType(val value: Int, val whiteGlyph: String, val blackGlyph: String) {
    PAWN(100, "♙", "♟"), KNIGHT(320, "♘", "♞"), BISHOP(330, "♗", "♝"),
    ROOK(500, "♖", "♜"), QUEEN(900, "♕", "♛"), KING(20000, "♔", "♚")
}

data class Piece(val type: PieceType, val color: Color) {
    fun glyph(): String = if (color == Color.WHITE) type.whiteGlyph else type.blackGlyph
}

data class Square(val row: Int, val col: Int)
data class Move(
    val from: Square, val to: Square,
    val promotion: PieceType? = null,
    val isEnPassant: Boolean = false,
    val isCastling: Boolean = false
)

private data class GameSnapshot(
    val board: Array<Array<Piece?>>,
    val wK: Boolean, val wQ: Boolean, val bK: Boolean, val bQ: Boolean,
    val epTarget: Square?, val halfMoveClock: Int
)

class ChessGame(var boardOriginX: Float = 40f, var boardOriginY: Float = 120f, var squareSize: Float = 100f) {
    val board: Array<Array<Piece?>> = Array(8) { arrayOfNulls(8) }
    var turn: Color = Color.WHITE
    var selected: Square? = null
    var legalMovesForSelected: List<Move> = emptyList()
    var lastMove: Move? = null
    var gameOverMessage: String? = null
    private var whiteCastleK = true; private var whiteCastleQ = true
    private var blackCastleK = true; private var blackCastleQ = true
    private var enPassantTarget: Square? = null
    private var halfMoveClock = 0
    private val positionCounts = mutableMapOf<String, Int>()
    var botElo: Int = 800
    var lastLoss: Int = 0
    private val playerAccuracyHistory = mutableListOf<Int>()
    var onSoundEvent: ((String) -> Unit)? = null

    init { reset() }

    fun reset() {
        for (r in 0..7) for (c in 0..7) board[r][c] = null
        val backRank = listOf(PieceType.ROOK, PieceType.KNIGHT, PieceType.BISHOP, PieceType.QUEEN,
            PieceType.KING, PieceType.BISHOP, PieceType.KNIGHT, PieceType.ROOK)
        for (c in 0..7) {
            board[0][c] = Piece(backRank[c], Color.BLACK)
            board[1][c] = Piece(PieceType.PAWN, Color.BLACK)
            board[6][c] = Piece(PieceType.PAWN, Color.WHITE)
            board[7][c] = Piece(backRank[c], Color.WHITE)
        }
        turn = Color.WHITE; selected = null; legalMovesForSelected = emptyList()
        lastMove = null; gameOverMessage = null
        whiteCastleK = true; whiteCastleQ = true; blackCastleK = true; blackCastleQ = true
        enPassantTarget = null; halfMoveClock = 0; positionCounts.clear(); recordPosition()
        playerAccuracyHistory.clear(); lastLoss = 0
    }

    fun handlePointerDown(px: Float, py: Float): Boolean {
        if (gameOverMessage != null || turn != Color.WHITE) return false
        val boardRect = Rect(boardOriginX, boardOriginY, squareSize * 8, squareSize * 8)
        if (!boardRect.contains(px, py)) { selected = null; legalMovesForSelected = emptyList(); return false }
        val col = ((px - boardOriginX) / squareSize).toInt().coerceIn(0, 7)
        val row = ((py - boardOriginY) / squareSize).toInt().coerceIn(0, 7)
        val clicked = Square(row, col)
        if (selected != null) {
            val chosenMove = legalMovesForSelected.find { it.to == clicked }
            if (chosenMove != null) { executePlayerMoveAndAdapt(chosenMove); return true }
        }
        val piece = board[row][col]
        if (piece != null && piece.color == Color.WHITE) {
            selected = clicked
            legalMovesForSelected = generateLegalMoves(Color.WHITE).filter { it.from == clicked }
            return true
        }
        selected = null; legalMovesForSelected = emptyList(); return false
    }

    private fun executePlayerMoveAndAdapt(move: Move) {
        val evalBefore = evaluateBoard(Color.WHITE)
        val bestReplyScore = findBestMoveWithScore(Color.WHITE, 2)?.second ?: evalBefore
        applyMove(move); lastMove = move; turn = Color.BLACK; recordPosition()
        onSoundEvent?.invoke(if (isInCheck(Color.BLACK)) "check" else "move")
        val afterMoveScore = -(findBestMoveWithScore(Color.BLACK, 1)?.second ?: evaluateBoard(Color.BLACK))
        lastLoss = (bestReplyScore - afterMoveScore).coerceAtLeast(0)
        adaptBotDifficulty(lastLoss)
        selected = null; legalMovesForSelected = emptyList()
        checkGameOver()
        if (gameOverMessage == null) makeAdaptiveBotMove()
    }

    private fun adaptBotDifficulty(centipawnLoss: Int) {
        playerAccuracyHistory.add(centipawnLoss)
        if (playerAccuracyHistory.size > 6) playerAccuracyHistory.removeAt(0)
        val avgLoss = playerAccuracyHistory.average()
        val delta = when { avgLoss < 30 -> 45; avgLoss < 80 -> 15; avgLoss < 180 -> -15; else -> -45 }
        botElo = (botElo + delta).coerceIn(400, 1800)
    }

    private fun makeAdaptiveBotMove() {
        val legal = generateLegalMoves(Color.BLACK)
        if (legal.isEmpty()) { checkGameOver(); return }
        val depth = when { botElo < 900 -> 1; botElo < 1400 -> 2; else -> 3 }
        val blunderChance = ((1800 - botElo) / 1400f).coerceIn(0.05f, 0.75f)
        val scored = legal.map { m ->
            val snap = snapshot(); applyMove(m)
            val score = -minimax(depth - 1, -99999, 99999, Color.WHITE)
            restore(snap); m to score
        }.sortedByDescending { it.second }
        val chosen = if (Random.nextFloat() < blunderChance && scored.size > 1) {
            scored[Random.nextInt(scored.size.coerceAtMost(if (botElo < 800) 6 else 3))].first
        } else scored.first().first
        applyMove(chosen); lastMove = chosen; turn = Color.WHITE; recordPosition()
        onSoundEvent?.invoke(if (isInCheck(Color.WHITE)) "check" else "move")
        checkGameOver()
    }

    private fun checkGameOver() {
        if (generateLegalMoves(turn).isEmpty()) {
            gameOverMessage = if (isInCheck(turn)) "Checkmate! ${turn.opposite()} wins." else "Draw (Stalemate)"
            return
        }
        if (halfMoveClock >= 100) { gameOverMessage = "Draw (50-move rule)"; return }
        if ((positionCounts[positionKey()] ?: 0) >= 3) { gameOverMessage = "Draw (Threefold repetition)"; return }
        if (isInsufficientMaterial()) gameOverMessage = "Draw (Insufficient material)"
    }

    private fun isInsufficientMaterial(): Boolean {
        val pieces = mutableListOf<Triple<Piece, Int, Int>>()
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c] ?: continue
            if (p.type != PieceType.KING) pieces.add(Triple(p, r, c))
        }
        if (pieces.isEmpty()) return true
        if (pieces.size == 1) return pieces[0].first.type == PieceType.BISHOP || pieces[0].first.type == PieceType.KNIGHT
        if (pieces.size == 2) {
            val (p1, r1, c1) = pieces[0]; val (p2, r2, c2) = pieces[1]
            if (p1.type == PieceType.BISHOP && p2.type == PieceType.BISHOP && p1.color != p2.color)
                return ((r1 + c1) % 2) == ((r2 + c2) % 2)
        }
        return false
    }

    private fun positionKey(): String {
        val sb = StringBuilder()
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            sb.append(if (p == null) '.' else "${p.color.name[0]}${p.type.name[0]}")
        }
        sb.append(turn.name[0])
        sb.append(if (whiteCastleK) 'K' else '-'); sb.append(if (whiteCastleQ) 'Q' else '-')
        sb.append(if (blackCastleK) 'k' else '-'); sb.append(if (blackCastleQ) 'q' else '-')
        sb.append(enPassantTarget?.let { "${it.row},${it.col}" } ?: "-")
        return sb.toString()
    }

    private fun recordPosition() { val k = positionKey(); positionCounts[k] = (positionCounts[k] ?: 0) + 1 }

    private fun findBestMoveWithScore(color: Color, depth: Int): Pair<Move, Int>? {
        val legal = generateLegalMoves(color)
        if (legal.isEmpty()) return null
        var bestMove = legal.first(); var bestScore = -99999
        for (m in legal) {
            val snap = snapshot(); applyMove(m)
            val score = -minimax(depth - 1, -99999, 99999, color.opposite())
            restore(snap)
            if (score > bestScore) { bestScore = score; bestMove = m }
        }
        return bestMove to bestScore
    }

    private fun minimax(depth: Int, alphaInit: Int, beta: Int, color: Color): Int {
        if (depth == 0) return evaluateBoard(color)
        val moves = generateLegalMoves(color)
        if (moves.isEmpty()) return if (isInCheck(color)) -20000 - depth else 0
        var alpha = alphaInit; var best = -99999
        for (m in moves) {
            val snap = snapshot(); applyMove(m)
            val score = -minimax(depth - 1, -beta, -alpha, color.opposite())
            restore(snap)
            if (score > best) best = score
            if (best > alpha) alpha = best
            if (alpha >= beta) break
        }
        return best
    }

    private fun evaluateBoard(perspective: Color): Int {
        var score = 0
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c] ?: continue
            val center = (3.5 - abs(r - 3.5) + 3.5 - abs(c - 3.5)).toInt() * 4
            val v = p.type.value + if (p.type != PieceType.KING) center else 0
            score += if (p.color == perspective) v else -v
        }
        return score
    }

    fun generateLegalMoves(color: Color): List<Move> {
        val result = mutableListOf<Move>()
        for (m in generatePseudoMoves(color, includeCastling = true)) {
            if (m.isCastling) {
                if (isInCheck(color)) continue
                val passCol = if (m.to.col > m.from.col) m.from.col + 1 else m.from.col - 1
                if (isSquareAttacked(Square(m.from.row, passCol), color.opposite())) continue
                if (isSquareAttacked(m.to, color.opposite())) continue
            }
            val snap = snapshot(); applyMove(m)
            val safe = !isInCheck(color); restore(snap)
            if (safe) result.add(m)
        }
        return result
    }

    private fun generatePseudoMoves(color: Color, includeCastling: Boolean): List<Move> {
        val moves = mutableListOf<Move>()
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c] ?: continue
            if (p.color != color) continue
            val from = Square(r, c)
            when (p.type) {
                PieceType.PAWN -> {
                    val dir = if (color == Color.WHITE) -1 else 1
                    val startRow = if (color == Color.WHITE) 6 else 1
                    val promoRow = if (color == Color.WHITE) 0 else 7
                    val nr = r + dir
                    if (nr in 0..7) {
                        if (board[nr][c] == null) {
                            moves.add(Move(from, Square(nr, c), if (nr == promoRow) PieceType.QUEEN else null))
                            if (r == startRow && board[r + dir * 2][c] == null) moves.add(Move(from, Square(r + dir * 2, c)))
                        }
                        for (dc in listOf(-1, 1)) {
                            val nc = c + dc
                            if (nc in 0..7) {
                                val t = board[nr][nc]
                                if (t != null && t.color == color.opposite())
                                    moves.add(Move(from, Square(nr, nc), if (nr == promoRow) PieceType.QUEEN else null))
                                else if (enPassantTarget != null && enPassantTarget!!.row == nr && enPassantTarget!!.col == nc)
                                    moves.add(Move(from, Square(nr, nc), isEnPassant = true))
                            }
                        }
                    }
                }
                PieceType.KNIGHT -> for ((dr, dc) in listOf(-2 to -1,-2 to 1,-1 to -2,-1 to 2,1 to -2,1 to 2,2 to -1,2 to 1)) {
                    val nr = r + dr; val nc = c + dc
                    if (nr in 0..7 && nc in 0..7 && board[nr][nc]?.color != color) moves.add(Move(from, Square(nr, nc)))
                }
                PieceType.BISHOP -> addSliding(moves, from, color, listOf(-1 to -1,-1 to 1,1 to -1,1 to 1))
                PieceType.ROOK -> addSliding(moves, from, color, listOf(-1 to 0,1 to 0,0 to -1,0 to 1))
                PieceType.QUEEN -> addSliding(moves, from, color, listOf(-1 to -1,-1 to 1,1 to -1,1 to 1,-1 to 0,1 to 0,0 to -1,0 to 1))
                PieceType.KING -> {
                    for (dr in -1..1) for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        val nr = r + dr; val nc = c + dc
                        if (nr in 0..7 && nc in 0..7 && board[nr][nc]?.color != color) moves.add(Move(from, Square(nr, nc)))
                    }
                    if (includeCastling) {
                        val hr = if (color == Color.WHITE) 7 else 0
                        if (r == hr && c == 4) {
                            val canK = if (color == Color.WHITE) whiteCastleK else blackCastleK
                            val canQ = if (color == Color.WHITE) whiteCastleQ else blackCastleQ
                            if (canK && board[hr][5] == null && board[hr][6] == null &&
                                board[hr][7]?.type == PieceType.ROOK && board[hr][7]?.color == color)
                                moves.add(Move(from, Square(hr, 6), isCastling = true))
                            if (canQ && board[hr][3] == null && board[hr][2] == null && board[hr][1] == null &&
                                board[hr][0]?.type == PieceType.ROOK && board[hr][0]?.color == color)
                                moves.add(Move(from, Square(hr, 2), isCastling = true))
                        }
                    }
                }
            }
        }
        return moves
    }

    private fun addSliding(out: MutableList<Move>, from: Square, color: Color, dirs: List<Pair<Int, Int>>) {
        for ((dr, dc) in dirs) {
            var r = from.row + dr; var c = from.col + dc
            while (r in 0..7 && c in 0..7) {
                val t = board[r][c]
                if (t == null) out.add(Move(from, Square(r, c)))
                else { if (t.color != color) out.add(Move(from, Square(r, c))); break }
                r += dr; c += dc
            }
        }
    }

    private fun isSquareAttacked(sq: Square, byColor: Color): Boolean =
        generatePseudoMoves(byColor, includeCastling = false).any { it.to == sq }

    fun isInCheck(color: Color): Boolean {
        var kp: Square? = null
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (p != null && p.type == PieceType.KING && p.color == color) kp = Square(r, c)
        }
        val king = kp ?: return false
        return isSquareAttacked(king, color.opposite())
    }

    private fun applyMove(m: Move) {
        val p = board[m.from.row][m.from.col] ?: return
        val captured = board[m.to.row][m.to.col] != null || m.isEnPassant
        halfMoveClock = if (p.type == PieceType.PAWN || captured) 0 else halfMoveClock + 1
        if (m.isEnPassant) board[m.from.row][m.to.col] = null
        board[m.from.row][m.from.col] = null
        board[m.to.row][m.to.col] = if (m.promotion != null) Piece(m.promotion, p.color) else p
        if (m.isCastling) {
            if (m.to.col == 6) { board[m.to.row][5] = board[m.to.row][7]; board[m.to.row][7] = null }
            else if (m.to.col == 2) { board[m.to.row][3] = board[m.to.row][0]; board[m.to.row][0] = null }
        }
        if (p.type == PieceType.KING) {
            if (p.color == Color.WHITE) { whiteCastleK = false; whiteCastleQ = false }
            else { blackCastleK = false; blackCastleQ = false }
        }
        if (m.from.row == 7 && m.from.col == 0 || m.to.row == 7 && m.to.col == 0) whiteCastleQ = false
        if (m.from.row == 7 && m.from.col == 7 || m.to.row == 7 && m.to.col == 7) whiteCastleK = false
        if (m.from.row == 0 && m.from.col == 0 || m.to.row == 0 && m.to.col == 0) blackCastleQ = false
        if (m.from.row == 0 && m.from.col == 7 || m.to.row == 0 && m.to.col == 7) blackCastleK = false
        enPassantTarget = if (p.type == PieceType.PAWN && abs(m.to.row - m.from.row) == 2)
            Square((m.from.row + m.to.row) / 2, m.from.col) else null
    }

    private fun snapshot(): GameSnapshot = GameSnapshot(
        Array(8) { r -> board[r].copyOf() }, whiteCastleK, whiteCastleQ, blackCastleK, blackCastleQ,
        enPassantTarget, halfMoveClock
    )

    private fun restore(s: GameSnapshot) {
        for (r in 0..7) for (c in 0..7) board[r][c] = s.board[r][c]
        whiteCastleK = s.wK; whiteCastleQ = s.wQ; blackCastleK = s.bK; blackCastleQ = s.bQ
        enPassantTarget = s.epTarget; halfMoveClock = s.halfMoveClock
    }
}

class ChessBoardView(context: Context, private val chess: ChessGame) : View(context) {
    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val restartButton = GuiButton(Rect(0f, 0f, 0f, 0f), "New Game") { chess.reset(); invalidate() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val boardSize = min(w * 0.94f, h * 0.68f)
        chess.squareSize = boardSize / 8f
        chess.boardOriginX = (w - boardSize) / 2f
        chess.boardOriginY = (h - boardSize) / 2f
        restartButton.bounds = Rect((w - 300f) / 2f, chess.boardOriginY + boardSize + 40f, 300f, 95f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(AndroidColor.parseColor("#312E2B"))
        val sq = chess.squareSize; val ox = chess.boardOriginX; val oy = chess.boardOriginY

        textPaint.color = AndroidColor.WHITE; textPaint.textSize = 48f
        canvas.drawText("Adaptive Bot  •  Elo ${chess.botElo}", width / 2f, oy - 75f, textPaint)
        textPaint.textSize = 34f; textPaint.color = AndroidColor.parseColor("#CCCCCC")
        val status = chess.gameOverMessage ?: if (chess.isInCheck(chess.turn)) "CHECK! (${chess.turn})" else "Turn: ${chess.turn}"
        canvas.drawText(status, width / 2f, oy - 28f, textPaint)

        for (r in 0..7) for (c in 0..7) {
            val left = ox + c * sq; val top = oy + r * sq
            paint.color = if ((r + c) % 2 == 0) AndroidColor.parseColor("#EEEED2") else AndroidColor.parseColor("#769656")
            canvas.drawRect(left, top, left + sq, top + sq, paint)
            val lm = chess.lastMove
            if (lm != null && ((lm.from.row == r && lm.from.col == c) || (lm.to.row == r && lm.to.col == c))) {
                paint.color = AndroidColor.parseColor("#F6F669"); paint.alpha = 135
                canvas.drawRect(left, top, left + sq, top + sq, paint); paint.alpha = 255
            }
            val sel = chess.selected
            if (sel != null && sel.row == r && sel.col == c) {
                paint.color = AndroidColor.parseColor("#BACA44")
                canvas.drawRect(left, top, left + sq, top + sq, paint)
            }
            val p = chess.board[r][c] ?: continue
            textPaint.textSize = sq * 0.78f
            textPaint.color = if (p.color == Color.WHITE) AndroidColor.WHITE else AndroidColor.parseColor("#1A1A1A")
            if (p.color == Color.WHITE) textPaint.setShadowLayer(4f, 0f, 2f, AndroidColor.BLACK) else textPaint.clearShadowLayer()
            canvas.drawText(p.glyph(), left + sq / 2f, top + sq * 0.76f, textPaint)
        }
        textPaint.clearShadowLayer()

        paint.color = AndroidColor.argb(110, 20, 20, 20)
        for (m in chess.legalMovesForSelected) {
            val cx = ox + m.to.col * sq + sq / 2f; val cy = oy + m.to.row * sq + sq / 2f
            if (chess.board[m.to.row][m.to.col] != null || m.isEnPassant) {
                paint.style = Paint.Style.STROKE; paint.strokeWidth = sq * 0.08f
                canvas.drawCircle(cx, cy, sq * 0.42f, paint); paint.style = Paint.Style.FILL
            } else canvas.drawCircle(cx, cy, sq * 0.16f, paint)
        }

        val b = restartButton.bounds
        paint.color = AndroidColor.parseColor("#81B64C")
        canvas.drawRoundRect(b.x, b.y, b.x + b.width, b.y + b.height, 18f, 18f, paint)
        textPaint.color = AndroidColor.WHITE; textPaint.textSize = 40f
        canvas.drawText(restartButton.label, b.x + b.width / 2f, b.y + b.height * 0.64f, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (restartButton.onPointerDown(event.x, event.y)) return true
                chess.handlePointerDown(event.x, event.y); invalidate(); return true
            }
            MotionEvent.ACTION_UP -> { restartButton.onPointerUp(event.x, event.y); invalidate() }
        }
        return true
    }
}

class MainActivity : Activity() {
    private val chess = ChessGame()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread.setDefaultUncaughtExceptionHandler { _, e -> runOnUiThread { showCrash(e) } }
        try {
            chess.onSoundEvent = { sound -> println("[Android Audio] $sound") }
            setContentView(ChessBoardView(this, chess))
        } catch (e: Throwable) { showCrash(e) }
    }
    private fun showCrash(e: Throwable) {
        val tv = TextView(this).apply {
            text = "CRASH:\n${e.stackTraceToString()}"; textSize = 13f
            setPadding(32, 64, 32, 32); setTextColor(AndroidColor.RED); setBackgroundColor(AndroidColor.BLACK)
        }
        setContentView(ScrollView(this).apply { addView(tv) })
    }
}

fun main() {
    val chess = ChessGame(boardOriginX = 0f, boardOriginY = 0f, squareSize = 100f)
    chess.onSoundEvent = { sound -> println("[PC Audio] $sound") }
    chess.handlePointerDown(450f, 650f); chess.handlePointerDown(450f, 450f)
    println("Adaptive Bot Elo: ${chess.botElo}")
}
