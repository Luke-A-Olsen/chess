package ui;

import chess.ChessBoard;
import chess.ChessGame;
import chess.ChessPiece;
import chess.ChessPosition;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static ui.EscapeSequences.*;

public class ChessBoardUI {
    private static final String LIGHT_SQUARE = SET_BG_COLOR_LIGHT_GREY;
    private static final String DARK_SQUARE = SET_BG_COLOR_DARK_GREY;
    private static final String LIGHT_HIGHLIGHT = SET_BG_COLOR_GREEN;
    private static final String DARK_HIGHLIGHT = SET_BG_COLOR_DARK_GREEN;
    private static final String WHITE_PIECE = SET_TEXT_COLOR_RED;
    private static final String BLACK_PIECE = SET_TEXT_COLOR_BLUE;
    private static final String EM_SPACE = "\u2003";

    public static String drawWhitePerspective(ChessBoard board) {
        return draw(board, true, Collections.emptySet());
    }

    public static String drawBlackPerspective(ChessBoard board) {
        return draw(board, false, Collections.emptySet());
    }

    public static String drawWhitePerspective(ChessBoard board, Collection<ChessPosition> highlights) {
        return draw(board, true, highlights);
    }

    public static String drawBlackPerspective(ChessBoard board, Collection<ChessPosition> highlights) {
        return draw(board, false, highlights);
    }

    private static String draw(ChessBoard board, boolean whitePerspective, Collection<ChessPosition> highlights) {
        Set<ChessPosition> highlighted = highlights == null ? Set.of() : new HashSet<>(highlights);
        StringBuilder output = new StringBuilder();
        output.append("\n");
        output.append(headerLetters(whitePerspective));

        int rowStart = whitePerspective ? 8 : 1;
        int rowEnd = whitePerspective ? 1 : 8;
        int rowStep = whitePerspective ? -1 : 1;
        int colStart = whitePerspective ? 1 : 8;
        int colEnd = whitePerspective ? 8 : 1;
        int colStep = whitePerspective ? 1 : -1;

        for (int row = rowStart; whitePerspective ? row >= rowEnd : row <= rowEnd; row += rowStep) {
            output.append(" ").append(row).append(" ");
            for (int col = colStart; whitePerspective ? col <= colEnd : col >= colEnd; col += colStep) {
                output.append(square(board, row, col, highlighted));
            }
            output.append(RESET_BG_COLOR).append(RESET_TEXT_COLOR);
            output.append(" ").append(row).append("\n");
        }

        output.append(headerLetters(whitePerspective));
        output.append(RESET_BG_COLOR).append(RESET_TEXT_COLOR);
        return output.toString();
    }

    private static String headerLetters(boolean whitePerspective) {
        StringBuilder letters = new StringBuilder("   ");
        if (whitePerspective) {
            for (char file = 'a'; file <= 'h'; file++) {
                letters.append(headerCell(file));
            }
        } else {
            for (char file = 'h'; file >= 'a'; file--) {
                letters.append(headerCell(file));
            }
        }
        letters.append("\n");
        return letters.toString();
    }

    // A board square is " " + em-space-wide glyph + " ", which is wider than three
    // regular characters. Padding with an em space keeps each letter over its column.
    private static String headerCell(char file) {
        return " " + file + EM_SPACE;
    }

    private static String square(ChessBoard board, int row, int col, Set<ChessPosition> highlights) {
        boolean light = (row + col) % 2 == 1;
        boolean highlighted = highlights.contains(new ChessPosition(row, col));
        String background;
        if (highlighted) {
            background = light ? LIGHT_HIGHLIGHT : DARK_HIGHLIGHT;
        } else {
            background = light ? LIGHT_SQUARE : DARK_SQUARE;
        }
        ChessPiece piece = board.getPiece(new ChessPosition(row, col));
        return background + pieceText(piece);
    }

    private static String pieceText(ChessPiece piece) {
        if (piece == null) {
            return EMPTY;
        }
        String color = piece.getTeamColor() == ChessGame.TeamColor.WHITE ? WHITE_PIECE : BLACK_PIECE;
        return color + unicodeFor(piece) + RESET_TEXT_COLOR;
    }

    private static String unicodeFor(ChessPiece piece) {
        boolean white = piece.getTeamColor() == ChessGame.TeamColor.WHITE;
        return switch (piece.getPieceType()) {
            case KING -> white ? WHITE_KING : BLACK_KING;
            case QUEEN -> white ? WHITE_QUEEN : BLACK_QUEEN;
            case BISHOP -> white ? WHITE_BISHOP : BLACK_BISHOP;
            case KNIGHT -> white ? WHITE_KNIGHT : BLACK_KNIGHT;
            case ROOK -> white ? WHITE_ROOK : BLACK_ROOK;
            case PAWN -> white ? WHITE_PAWN : BLACK_PAWN;
        };
    }
}
