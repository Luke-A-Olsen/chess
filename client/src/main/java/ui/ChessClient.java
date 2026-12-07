package ui;

import chess.ChessGame;
import chess.ChessMove;
import chess.ChessPiece;
import chess.ChessPosition;
import client.GameListEntry;
import client.ListGamesResult;
import client.ResponseException;
import client.ServerFacade;
import client.ServerMessageObserver;
import client.WebsocketCommunicator;
import model.AuthData;
import websocket.commands.MakeMoveCommand;
import websocket.commands.UserGameCommand;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;
import websocket.messages.ServerMessage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class ChessClient implements ServerMessageObserver {
    private enum State {
        PRELOGIN,
        POSTLOGIN,
        GAMEPLAY
    }

    private final String serverUrl;
    private final ServerFacade server;
    private State state = State.PRELOGIN;
    private String authToken;
    private String username;
    private List<GameListEntry> gameList = new ArrayList<>();
    private WebsocketCommunicator websocket;
    private Integer currentGameID;
    private ChessGame.TeamColor playerColor;
    private ChessGame currentGame;

    public ChessClient(String serverUrl) {
        this.serverUrl = serverUrl;
        server = new ServerFacade(serverUrl);
    }

    public String eval(String input) {
        try {
            if (input == null) {
                return "";
            }
            var tokens = input.trim().split("\\s+");
            if (tokens.length == 1 && tokens[0].isEmpty()) {
                return "";
            }
            var command = tokens[0].toLowerCase();
            var params = Arrays.copyOfRange(tokens, 1, tokens.length);

            return switch (state) {
                case PRELOGIN -> evalPrelogin(command, params);
                case POSTLOGIN -> evalPostlogin(command, params);
                case GAMEPLAY -> evalGameplay(command, params);
            };
        } catch (ResponseException ex) {
            return friendlyError(ex);
        } catch (Exception ex) {
            return "Something went wrong. Please try again.";
        }
    }

    public String promptLabel() {
        return switch (state) {
            case PRELOGIN -> "[LOGGED_OUT]";
            case POSTLOGIN -> "[LOGGED_IN]";
            case GAMEPLAY -> playerColor == null ? "[OBSERVING]" : "[PLAYING]";
        };
    }

    @Override
    public void notify(ServerMessage message) {
        if (message == null || message.getServerMessageType() == null) {
            return;
        }

        String output = switch (message.getServerMessageType()) {
            case LOAD_GAME -> {
                Object game = ((LoadGameMessage) message).getGame();
                if (game instanceof ChessGame chessGame) {
                    currentGame = chessGame;
                    yield drawCurrentBoard();
                }
                yield "Received a game update.";
            }
            case NOTIFICATION -> ((NotificationMessage) message).getMessage();
            case ERROR -> ((ErrorMessage) message).getErrorMessage();
        };

        if (output != null && !output.isBlank()) {
            System.out.print("\n" + output + "\n" + promptLabel() + " >>> ");
        }
    }

    private String evalPrelogin(String command, String[] params) throws ResponseException {
        return switch (command) {
            case "help" -> preloginHelp();
            case "quit", "exit" -> "quit";
            case "login" -> login(params);
            case "register" -> register(params);
            case "logout", "create", "list", "play", "observe" ->
                    "You must be logged in to use that command. Type 'help' for options.";
            default -> "Unknown command. Type 'help' to see available commands.";
        };
    }

    private String evalPostlogin(String command, String[] params) throws ResponseException {
        return switch (command) {
            case "help" -> postloginHelp();
            case "quit", "exit" -> "quit";
            case "logout" -> logout();
            case "create" -> createGame(params);
            case "list" -> listGames();
            case "play" -> playGame(params);
            case "observe" -> observeGame(params);
            case "login", "register" ->
                    "You are already logged in. Type 'logout' first or 'help' for options.";
            default -> "Unknown command. Type 'help' to see available commands.";
        };
    }

    private String evalGameplay(String command, String[] params) {
        return switch (command) {
            case "help" -> gameplayHelp();
            case "redraw" -> redrawBoard();
            case "leave" -> leaveGame();
            case "move" -> makeMove(params);
            case "resign" -> resign(params);
            case "highlight" -> highlightMoves(params);
            case "quit", "exit" -> "quit";
            default -> "Unknown command. Type 'help' for options.";
        };
    }

    private String redrawBoard() {
        if (currentGame == null) {
            return "No game loaded yet.";
        }
        return drawCurrentBoard();
    }

    private String leaveGame() {
        try {
            if (websocket != null && currentGameID != null) {
                websocket.send(new UserGameCommand(UserGameCommand.CommandType.LEAVE, authToken, currentGameID));
            }
        } catch (Exception ignored) {
            // Still return to post-login even if the leave message fails.
        }
        exitGameplay();
        return "Left the game.";
    }

    private String makeMove(String[] params) {
        if (playerColor == null) {
            return "Observers cannot make moves.";
        }
        if (params.length < 2 || params.length > 3) {
            return "Expected: move <FROM> <TO> [PROMOTION]";
        }
        if (websocket == null || currentGameID == null) {
            return "Not connected to a game.";
        }

        ChessPosition start = parsePosition(params[0]);
        ChessPosition end = parsePosition(params[1]);
        if (start == null || end == null) {
            return "Squares must look like e2 or e4.";
        }

        ChessPiece.PieceType promotion = null;
        if (params.length == 3) {
            promotion = parsePromotion(params[2]);
            if (promotion == null) {
                return "Promotion must be QUEEN, ROOK, BISHOP, or KNIGHT.";
            }
        }

        try {
            websocket.send(new MakeMoveCommand(authToken, currentGameID, new ChessMove(start, end, promotion)));
            return "";
        } catch (Exception ex) {
            return "Unable to send move (" + ex.getMessage() + "). Try leaving and rejoining the game.";
        }
    }

    private String resign(String[] params) {
        if (playerColor == null) {
            return "Observers cannot resign.";
        }
        if (params.length == 0) {
            return "Are you sure you want to resign? Type 'resign yes' to confirm.";
        }
        if (params.length != 1 || !params[0].equalsIgnoreCase("yes")) {
            return "Resign cancelled. Type 'resign yes' to confirm.";
        }
        if (websocket == null || currentGameID == null) {
            return "Not connected to a game.";
        }

        try {
            websocket.send(new UserGameCommand(UserGameCommand.CommandType.RESIGN, authToken, currentGameID));
            return "You resigned. Type 'leave' when you are ready to exit the game.";
        } catch (Exception ex) {
            return "Unable to resign. Please try again.";
        }
    }

    private String highlightMoves(String[] params) {
        if (params.length != 1) {
            return "Expected: highlight <SQUARE>";
        }
        if (currentGame == null || currentGame.getBoard() == null) {
            return "No game loaded yet.";
        }

        ChessPosition start = parsePosition(params[0]);
        if (start == null) {
            return "Square must look like e2.";
        }

        Collection<ChessMove> moves = currentGame.validMoves(start);
        if (moves == null) {
            return "No piece on that square.";
        }

        Set<ChessPosition> highlights = new HashSet<>();
        highlights.add(start);
        for (ChessMove move : moves) {
            highlights.add(move.getEndPosition());
        }
        return drawCurrentBoard(highlights);
    }

    private ChessPosition parsePosition(String square) {
        if (square == null || square.length() != 2) {
            return null;
        }
        char file = Character.toLowerCase(square.charAt(0));
        char rank = square.charAt(1);
        if (file < 'a' || file > 'h' || rank < '1' || rank > '8') {
            return null;
        }
        return new ChessPosition(rank - '0', file - 'a' + 1);
    }

    private ChessPiece.PieceType parsePromotion(String value) {
        return switch (value.toUpperCase()) {
            case "Q", "QUEEN" -> ChessPiece.PieceType.QUEEN;
            case "R", "ROOK" -> ChessPiece.PieceType.ROOK;
            case "B", "BISHOP" -> ChessPiece.PieceType.BISHOP;
            case "N", "KNIGHT" -> ChessPiece.PieceType.KNIGHT;
            default -> null;
        };
    }

    private void exitGameplay() {
        closeWebsocket();
        currentGameID = null;
        playerColor = null;
        currentGame = null;
        state = State.POSTLOGIN;
    }

    private String gameplayHelp() {
        return """
                Available commands:
                  help                         - show this help text
                  redraw                       - redraw the chess board
                  leave                        - leave the game and return to the post-login menu
                  move <FROM> <TO> [PROMOTION] - make a move (example: move e2 e4)
                  resign                       - forfeit the game after confirmation
                  highlight <SQUARE>           - highlight legal moves for a piece
                """;
    }

    private String login(String[] params) throws ResponseException {
        if (params.length != 2) {
            return "Expected: login <username> <password>";
        }
        AuthData auth = server.login(params[0], params[1]);
        beginSession(auth);
        return "Logged in as " + username + ".";
    }

    private String register(String[] params) throws ResponseException {
        if (params.length != 3) {
            return "Expected: register <username> <password> <email>";
        }
        AuthData auth = server.register(params[0], params[1], params[2]);
        beginSession(auth);
        return "Registered and logged in as " + username + ".";
    }

    private String logout() {
        try {
            if (authToken != null) {
                server.logout(authToken);
            }
        } catch (ResponseException ignored) {
            // Clear local state even if the server session is already invalid.
        }
        clearSession();
        return "Logged out.";
    }

    private String createGame(String[] params) throws ResponseException {
        if (params.length < 1) {
            return "Expected: create <NAME>";
        }
        String gameName = String.join(" ", params);
        server.createGame(authToken, gameName);
        return "Created game \"" + gameName + "\".";
    }

    private String listGames() throws ResponseException {
        ListGamesResult result = server.listGames(authToken);
        gameList = new ArrayList<>(result.games());
        if (gameList.isEmpty()) {
            return "No games available.";
        }

        StringBuilder output = new StringBuilder("Games:\n");
        for (int i = 0; i < gameList.size(); i++) {
            GameListEntry game = gameList.get(i);
            String white = game.whiteUsername() == null ? "(empty)" : game.whiteUsername();
            String black = game.blackUsername() == null ? "(empty)" : game.blackUsername();
            output.append(String.format("  %d. %s\tWhite: %s\tBlack: %s%n",
                    i + 1, game.gameName(), white, black));
        }
        return output.toString().stripTrailing();
    }

    private String playGame(String[] params) throws ResponseException {
        if (params.length != 2) {
            return "Expected: play <LIST_NUMBER> <WHITE|BLACK>";
        }

        Integer listNumber = parsePositiveInt(params[0]);
        if (listNumber == null) {
            return "Game number must be a positive integer.";
        }

        String color = params[1].toUpperCase();
        if (!color.equals("WHITE") && !color.equals("BLACK")) {
            return "Player color must be WHITE or BLACK.";
        }

        GameListEntry game = gameFromListNumber(listNumber);
        if (game == null) {
            return "Invalid game number. Run 'list' and choose a valid number.";
        }

        server.joinGame(authToken, color, game.gameID());
        ChessGame.TeamColor teamColor = color.equals("WHITE")
                ? ChessGame.TeamColor.WHITE
                : ChessGame.TeamColor.BLACK;
        return enterGameplay(game.gameID(), teamColor, "Joined \"" + game.gameName() + "\" as " + color + ".");
    }

    private String observeGame(String[] params) {
        if (params.length != 1) {
            return "Expected: observe <LIST_NUMBER>";
        }

        Integer listNumber = parsePositiveInt(params[0]);
        if (listNumber == null) {
            return "Game number must be a positive integer.";
        }

        GameListEntry game = gameFromListNumber(listNumber);
        if (game == null) {
            return "Invalid game number. Run 'list' and choose a valid number.";
        }

        return enterGameplay(game.gameID(), null, "Observing \"" + game.gameName() + "\".");
    }

    private String enterGameplay(int gameID, ChessGame.TeamColor color, String successMessage) {
        try {
            closeWebsocket();
            websocket = new WebsocketCommunicator(serverUrl, this);
            websocket.send(new UserGameCommand(UserGameCommand.CommandType.CONNECT, authToken, gameID));
            currentGameID = gameID;
            playerColor = color;
            currentGame = null;
            state = State.GAMEPLAY;
            return successMessage;
        } catch (Exception ex) {
            closeWebsocket();
            currentGameID = null;
            playerColor = null;
            currentGame = null;
            state = State.POSTLOGIN;
            return "Unable to connect to the game. Please try again.";
        }
    }

    private String drawCurrentBoard() {
        return drawCurrentBoard(Collections.emptySet());
    }

    private String drawCurrentBoard(Collection<ChessPosition> highlights) {
        if (currentGame == null || currentGame.getBoard() == null) {
            return "";
        }
        if (playerColor == ChessGame.TeamColor.BLACK) {
            return ChessBoardUI.drawBlackPerspective(currentGame.getBoard(), highlights);
        }
        return ChessBoardUI.drawWhitePerspective(currentGame.getBoard(), highlights);
    }

    private void beginSession(AuthData auth) {
        authToken = auth.authToken();
        username = auth.username();
        gameList = new ArrayList<>();
        state = State.POSTLOGIN;
    }

    private void clearSession() {
        closeWebsocket();
        authToken = null;
        username = null;
        gameList = new ArrayList<>();
        currentGameID = null;
        playerColor = null;
        currentGame = null;
        state = State.PRELOGIN;
    }

    private void closeWebsocket() {
        if (websocket != null) {
            try {
                websocket.close();
            } catch (Exception ignored) {
                // Ignore close failures while cleaning up local state.
            }
            websocket = null;
        }
    }

    private GameListEntry gameFromListNumber(int listNumber) {
        if (listNumber < 1 || listNumber > gameList.size()) {
            return null;
        }
        return gameList.get(listNumber - 1);
    }

    private Integer parsePositiveInt(String value) {
        try {
            int number = Integer.parseInt(value);
            return number > 0 ? number : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String friendlyError(ResponseException ex) {
        return switch (ex.statusCode()) {
            case 400 -> "Invalid request. Check your input and try again.";
            case 401 -> "Unable to authorize that request. Check your credentials.";
            case 403 -> "That username or player spot is already taken.";
            default -> {
                String message = ex.getMessage();
                if (message == null || message.isBlank()) {
                    yield "Something went wrong. Please try again.";
                }
                yield message;
            }
        };
    }

    private String preloginHelp() {
        return """
                Available commands:
                  help                 - show this help text
                  quit                 - exit the program
                  login <u> <p>        - log in with username and password
                  register <u> <p> <e> - create an account and log in
                """;
    }

    private String postloginHelp() {
        return """
                Available commands:
                  help                      - show this help text
                  logout                    - log out and return to the prelogin menu
                  create <NAME>             - create a new game
                  list                      - list existing games
                  play <#> <WHITE|BLACK>    - join a game as a player
                  observe <#>               - observe a game
                  quit                      - exit the program
                """;
    }
}
