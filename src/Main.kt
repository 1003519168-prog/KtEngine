package com.engine.app

import android.app.Activity
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceView
import kotlin.math.abs
import kotlin.random.Random

// 1. SHARED RECT GUI
data class Rect(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun contains(px: Float, py: Float): Boolean =
        px >= x && px <= x + width && py >= y && py <= y + height
}

class GuiButton(val bounds: Rect, val onClick: () -> Unit) {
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

// 2. ADAPTIVE CHESS VS BOT (Chess.com style)
enum class Color { WHITE, BLACK; fun opposite() = if (this == WHITE) BLACK else WHITE }
enum class PieceType(val value: Int, val symbol: Char) {
    PAWN(100, 'P'), KNIGHT(320, 'N'), BISHOP(330, 'B'),
    ROOK(500, 'R'), QUEEN(900, 'Q'), KING(20000, 'K')
}

data class Piece(val type: PieceType, val color: Color)
data class Square(val row: Int, val col: Int)
data class Move(val from: Square, val to: Square, val promotion: PieceType? = null)

class ChessGame(
    var boardOriginX: Float = 40f,
    var boardOriginY: Float = 120f,
    var squareSize: Float = 100f
) {
    val board: Array<Array<Piece?>> = Array(8) { arrayOfNulls(8) }
    var turn: Color = Color.WHITE
    var selected: Square? = null
    var legalMovesForSelected: List<Move> = emptyList()
    var gameOverMessage: String? = null

    var botElo: Int = 800
    private val playerAccuracyHistory = mutableListOf<Int>()
    var onSoundEvent: ((String) -> Unit)? = null

    init { reset() }

    fun reset() {
        for (r in 0..7) for (c in 0..7) board[r][c] = null
        val backRank = listOf(
            PieceType.ROOK, PieceType.KNIGHT, PieceType.BISHOP, PieceType.QUEEN,
            PieceType.KING, PieceType.BISHOP, PieceType.KNIGHT, PieceType.ROOK
        )
        for (c in 0..7) {
            board[0][c] = Piece(backRank[c], Color.BLACK)
            board[1][c] = Piece(PieceType.PAWN, Color.BLACK)
            board[6][c] = Piece(PieceType.PAWN, Color.WHITE)
            board[7][c] = Piece(backRank[c], Color.WHITE)
        }
        turn = Color.WHITE
        selected = null
        legalMovesForSelected = emptyList()
        gameOverMessage = null
        playerAccuracyHistory.clear()
    }

    fun handlePointerDown(px: Float, py: Float): Boolean {
        if (gameOverMessage != null || turn != Color.WHITE) return false

        val boardRect = Rect(boardOriginX, boardOriginY, squareSize * 8, squareSize * 8)
        if (!boardRect.contains(px, py)) {
            selected = null
            legalMovesForSelected = emptyList()
            return false
        }

        val col = ((px - boardOriginX) / squareSize).toInt().coerceIn(0, 7)
        val row = ((py - boardOriginY) / squareSize).toInt().coerceIn(0, 7)
        val clicked = Square(row, col)

        val currentSelected = selected
        if (currentSelected != null) {
            val chosenMove = legalMovesForSelected.find { it.to == clicked }
            if (chosenMove != null) {
                executePlayerMoveAndAdapt(chosenMove)
                return true
            }
        }

        val piece = board[row][col]
        if (piece != null && piece.color == Color.WHITE) {
            selected = clicked
            legalMovesForSelected = generateLegalMoves(Color.WHITE).filter { it.from == clicked }
            return true
        }

        selected = null
        legalMovesForSelected = emptyList()
        return false
    }

    private fun executePlayerMoveAndAdapt(move: Move) {
        val evalBefore = evaluateBoard(Color.WHITE)
        val bestReplyScore = findBestMoveWithScore(Color.WHITE, depth = 2)?.second ?: evalBefore

        applyMove(move)
        onSoundEvent?.invoke(if (isInCheck(Color.BLACK)) "check" else "move")

        val afterMoveScore = -(findBestMoveWithScore(Color.BLACK, depth = 1)?.second ?: evaluateBoard(Color.BLACK))
        adaptBotDifficulty((bestReplyScore - afterMoveScore).coerceAtLeast(0))

        selected = null
        legalMovesForSelected = emptyList()
        turn = Color.BLACK

        checkGameOver()
        if (gameOverMessage == null) makeAdaptiveBotMove()
    }

    private fun adaptBotDifficulty(centipawnLoss: Int) {
        playerAccuracyHistory.add(centipawnLoss)
        if (playerAccuracyHistory.size > 6) playerAccuracyHistory.removeAt(0)
        val avgLoss = playerAccuracyHistory.average()

        val delta = when {
            avgLoss < 30 -> +45
            avgLoss < 80 -> +15
            avgLoss < 180 -> -15
            else -> -45
        }
        botElo = (botElo + delta).coerceIn(400, 1800)
    }

    private fun makeAdaptiveBotMove() {
        val legal = generateLegalMoves(Color.BLACK)
        if (legal.isEmpty()) { checkGameOver(); return }

        val depth = when {
            botElo < 900 -> 1
            botElo < 1400 -> 2
            else -> 3
        }
        val blunderChance = ((1800 - botElo) / 1400f).coerceIn(0.05f, 0.75f)

        val scoredMoves = legal.map { move ->
            val snap = snapshotBoard()
            applyMove(move)
            val score = -minimax(depth - 1, -99999, 99999, Color.WHITE)
            restoreBoard(snap)
            move to score
        }.sortedByDescending { it.second }

        val chosen = if (Random.nextFloat() < blunderChance && scoredMoves.size > 1) {
            val poolSize = scoredMoves.size.coerceAtMost(if (botElo < 800) 6 else 3)
            scoredMoves[Random.nextInt(poolSize)].first
        } else {
            scoredMoves.first().first
        }

        applyMove(chosen)
        onSoundEvent?.invoke(if (isInCheck(Color.WHITE)) "check" else "move")
        turn = Color.WHITE
        checkGameOver()
    }

    private fun checkGameOver() {
        if (generateLegalMoves(turn).isEmpty()) {
            gameOverMessage = if (isInCheck(turn)) "Checkmate! ${turn.opposite()} wins." else "Stalemate! Draw."
        }
    }

    private fun findBestMoveWithScore(color: Color, depth: Int): Pair<Move, Int>? {
        val legal = generateLegalMoves(color)
        if (legal.isEmpty()) return null
        var bestMove = legal.first()
        var bestScore = -99999
        for (m in legal) {
            val snap = snapshotBoard()
            applyMove(m)
            val score = -minimax(depth - 1, -99999, 99999, color.opposite())
            restoreBoard(snap)
            if (score > bestScore) { bestScore = score; bestMove = m }
        }
        return bestMove to bestScore
    }

    private fun minimax(depth: Int, alphaInit: Int, beta: Int, color: Color): Int {
        if (depth == 0) return evaluateBoard(color)
        val moves = generateLegalMoves(color)
        if (moves.isEmpty()) return if (isInCheck(color)) -20000 - depth else 0
        var alpha = alphaInit
        var best = -99999
        for (m in moves) {
            val snap = snapshotBoard()
            applyMove(m)
            val score = -minimax(depth - 1, -beta, -alpha, color.opposite())
            restoreBoard(snap)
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
            val centerBonus = (3.5 - abs(r - 3.5) + 3.5 - abs(c - 3.5)).toInt() * 4
            val v = p.type.value + if (p.type != PieceType.KING) centerBonus else 0
            score += if (p.color == perspective) v else -v
        }
        return score
    }

    fun generateLegalMoves(color: Color): List<Move> =
        generatePseudoMoves(color).filter { move ->
            val snap = snapshotBoard()
            applyMove(move)
            val safe = !isInCheck(color)
            restoreBoard(snap)
            safe
        }

    private fun generatePseudoMoves(color: Color): List<Move> {
        val moves = mutableListOf<Move>()
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c] ?: continue
            if (p.color != color) continue
            val from = Square(r, c)
            when (p.type) {
                PieceType.PAWN -> {
                    val dir = if (color == Color.WHITE) -1 else 1
                    val startRow = if (color == Color.WHITE) 6 else 1
                    val nr = r + dir
                    if (nr in 0..7) {
                        if (board[nr][c] == null) {
                            moves.add(Move(from, Square(nr, c), if (nr == 0 || nr == 7) PieceType.QUEEN else null))
                            if (r == startRow && board[r + dir * 2][c] == null) {
                                moves.add(Move(from, Square(r + dir * 2, c)))
                            }
                        }
                        for (dc in listOf(-1, 1)) {
                            val nc = c + dc
                            if (nc in 0..7 && board[nr][nc]?.color == color.opposite()) {
                                moves.add(Move(from, Square(nr, nc), if (nr == 0 || nr == 7) PieceType.QUEEN else null))
                            }
                        }
                    }
                }
                PieceType.KNIGHT -> {
                    for ((dr, dc) in listOf(-2 to -1, -2 to 1, -1 to -2, -1 to 2, 1 to -2, 1 to 2, 2 to -1, 2 to 1)) {
                        val nr = r + dr; val nc = c + dc
                        if (nr in 0..7 && nc in 0..7 && board[nr][nc]?.color != color) moves.add(Move(from, Square(nr, nc)))
                    }
                }
                PieceType.BISHOP -> addSlidingMoves(moves, from, color, listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1))
                PieceType.ROOK -> addSlidingMoves(moves, from, color, listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1))
                PieceType.QUEEN -> addSlidingMoves(moves, from, color, listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1, -1 to 0, 1 to 0, 0 to -1, 0 to 1))
                PieceType.KING -> {
                    for (dr in -1..1) for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        val nr = r + dr; val nc = c + dc
                        if (nr in 0..7 && nc in 0..7 && board[nr][nc]?.color != color) moves.add(Move(from, Square(nr, nc)))
                    }
                }
            }
        }
        return moves
    }

    private fun addSlidingMoves(out: MutableList<Move>, from: Square, color: Color, dirs: List<Pair<Int, Int>>) {
        for ((dr, dc) in dirs) {
            var r = from.row + dr; var c = from.col + dc
            while (r in 0..7 && c in 0..7) {
                val target = board[r][c]
                if (target == null) out.add(Move(from, Square(r, c)))
                else {
                    if (target.color != color) out.add(Move(from, Square(r, c)))
                    break
                }
                r += dr; c += dc
            }
        }
    }

    private fun isInCheck(color: Color): Boolean {
        var kingPos: Square? = null
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (p != null && p.type == PieceType.KING && p.color == color) kingPos = Square(r, c)
        }
        val kp = kingPos ?: return false
        return generatePseudoMoves(color.opposite()).any { it.to == kp }
    }

    private fun applyMove(move: Move) {
        val p = board[move.from.row][move.from.col] ?: return
        board[move.from.row][move.from.col] = null
        board[move.to.row][move.to.col] = if (move.promotion != null) Piece(move.promotion, p.color) else p
    }

    private fun snapshotBoard(): Array<Array<Piece?>> = Array(8) { r -> board[r].copyOf() }
    private fun restoreBoard(snap: Array<Array<Piece?>>) {
        for (r in 0..7) for (c in 0..7) board[r][c] = snap[r][c]
    }
}

// 3. ANDROID ENTRYPOINT
class MainActivity : Activity() {
    private val chess = ChessGame()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        chess.onSoundEvent = { sound -> println("[Android Audio] $sound") }
        setContentView(SurfaceView(this))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            return chess.handlePointerDown(event.x, event.y)
        }
        return super.onTouchEvent(event)
    }
}

// 4. PC / WINDOWS ENTRYPOINT
fun main() {
    val chess = ChessGame(boardOriginX = 0f, boardOriginY = 0f, squareSize = 100f)
    chess.onSoundEvent = { sound -> println("[PC Audio] $sound") }
    chess.handlePointerDown(450f, 650f)
    chess.handlePointerDown(450f, 450f)
    println("Adaptive Bot Elo: ${chess.botElo}")
}
