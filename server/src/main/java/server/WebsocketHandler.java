package server;

import chess.ChessGame;
import chess.ChessMove;
import chess.ChessPosition;
import chess.InvalidMoveException;
import com.google.gson.Gson;
import dataaccess.AuthDAO;
import dataaccess.DataAccessException;
import dataaccess.GameDAO;
import io.javalin.Javalin;
import io.javalin.websocket.WsContext;
import model.AuthData;
import model.GameData;
import websocket.commands.MakeMoveCommand;
import websocket.commands.UserGameCommand;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;
import websocket.messages.ServerMessage;

/**
 * Registers the /ws endpoint and routes gameplay commands.
 */
public class WebsocketHandler {
    private final ConnectionManager connections = new ConnectionManager();
    private final AuthDAO authDAO;
    private final GameDAO gameDAO;
    private final Gson serializer = new Gson();

    public WebsocketHandler(AuthDAO authDAO, GameDAO gameDAO) {
        this.authDAO = authDAO;
        this.gameDAO = gameDAO;
    }

    public void register(Javalin javalin) {
        javalin.ws("/ws", ws -> {
            ws.onConnect(ctx -> ctx.enableAutomaticPings());
            ws.onClose(this::onClose);
            ws.onMessage(ctx -> onMessage(ctx, ctx.message()));
        });
    }

    private void onClose(WsContext session) {
        Integer gameID = connections.gameID(session);
        connections.remove(session);
        if (gameID != null) {
            maybeDeleteFinishedGame(gameID);
        }
    }

    private void onMessage(WsContext session, String messageJson) {
        UserGameCommand command = serializer.fromJson(messageJson, UserGameCommand.class);
        if (command == null || command.getCommandType() == null) {
            send(session, new ErrorMessage("Error: invalid command"));
            return;
        }

        switch (command.getCommandType()) {
            case CONNECT -> connect(session, command);
            case MAKE_MOVE -> makeMove(session, serializer.fromJson(messageJson, MakeMoveCommand.class));
            case LEAVE -> leave(session, command);
            case RESIGN -> resign(session, command);
        }
    }

    private void connect(WsContext session, UserGameCommand command) {
        try {
            AuthData auth = requireAuth(command.getAuthToken());
            GameData game = requireGame(command.getGameID());

            connections.add(game.gameID(), auth.username(), session);
            send(session, new LoadGameMessage(game.game()));
            broadcastExcept(game.gameID(), session,
                    new NotificationMessage(connectNotification(auth.username(), game)));
        } catch (Exception ex) {
            send(session, new ErrorMessage(errorText(ex)));
        }
    }

    private void makeMove(WsContext session, MakeMoveCommand command) {
        try {
            AuthData auth = requireAuth(command.getAuthToken());
            GameData game = requireGame(command.getGameID());
            ChessMove move = command.getMove();
            if (move == null) {
                throw new IllegalArgumentException("Error: bad request");
            }

            ChessGame.TeamColor playerColor = playerColor(auth.username(), game);
            if (playerColor == null) {
                throw new IllegalArgumentException("Error: observers cannot make moves");
            }

            ChessGame chessGame = game.game();
            if (chessGame.isGameOver()) {
                throw new IllegalArgumentException("Error: game is over");
            }
            if (playerColor != chessGame.getTeamTurn()) {
                throw new IllegalArgumentException("Error: not your turn");
            }

            chessGame.makeMove(move);
            String statusNotification = statusNotification(game, chessGame);
            ChessGame.TeamColor teamToMove = chessGame.getTeamTurn();
            if (chessGame.isInCheckmate(teamToMove) || chessGame.isInStalemate(teamToMove)) {
                chessGame.setGameOver(true);
            }

            GameData updated = new GameData(
                    game.gameID(), game.whiteUsername(), game.blackUsername(), game.gameName(), chessGame);
            gameDAO.updateGame(updated);

            LoadGameMessage loadGame = new LoadGameMessage(chessGame);
            broadcast(game.gameID(), loadGame);
            broadcastExcept(game.gameID(), session,
                    new NotificationMessage(moveNotification(auth.username(), move)));
            if (statusNotification != null) {
                broadcast(game.gameID(), new NotificationMessage(statusNotification));
            }
        } catch (InvalidMoveException ex) {
            send(session, new ErrorMessage("Error: invalid move"));
        } catch (Exception ex) {
            send(session, new ErrorMessage(errorText(ex)));
        }
    }

    private void leave(WsContext session, UserGameCommand command) {
        try {
            AuthData auth = requireAuth(command.getAuthToken());
            GameData game = requireGame(command.getGameID());

            ChessGame.TeamColor color = playerColor(auth.username(), game);
            if (color == ChessGame.TeamColor.WHITE) {
                gameDAO.updateGame(new GameData(
                        game.gameID(), null, game.blackUsername(), game.gameName(), game.game()));
            } else if (color == ChessGame.TeamColor.BLACK) {
                gameDAO.updateGame(new GameData(
                        game.gameID(), game.whiteUsername(), null, game.gameName(), game.game()));
            }

            broadcastExcept(game.gameID(), session,
                    new NotificationMessage(auth.username() + " left the game"));
            connections.remove(session);
            maybeDeleteFinishedGame(game.gameID());
        } catch (Exception ex) {
            send(session, new ErrorMessage(errorText(ex)));
        }
    }

    private void maybeDeleteFinishedGame(int gameID) {
        if (!connections.sessionsForGame(gameID).isEmpty()) {
            return;
        }
        try {
            GameData game = gameDAO.getGame(gameID);
            if (game != null && game.game() != null && game.game().isGameOver()) {
                gameDAO.deleteGame(gameID);
            }
        } catch (DataAccessException ignored) {
        }
    }

    private void resign(WsContext session, UserGameCommand command) {
        try {
            AuthData auth = requireAuth(command.getAuthToken());
            GameData game = requireGame(command.getGameID());

            if (playerColor(auth.username(), game) == null) {
                throw new IllegalArgumentException("Error: observers cannot resign");
            }

            ChessGame chessGame = game.game();
            if (chessGame.isGameOver()) {
                throw new IllegalArgumentException("Error: game is over");
            }

            chessGame.setGameOver(true);
            gameDAO.updateGame(new GameData(
                    game.gameID(), game.whiteUsername(), game.blackUsername(), game.gameName(), chessGame));
            broadcast(game.gameID(), new NotificationMessage(auth.username() + " resigned"));
        } catch (Exception ex) {
            send(session, new ErrorMessage(errorText(ex)));
        }
    }

    private AuthData requireAuth(String authToken) throws DataAccessException {
        if (authToken == null || authToken.isBlank()) {
            throw new IllegalArgumentException("Error: unauthorized");
        }
        AuthData auth = authDAO.getAuth(authToken);
        if (auth == null) {
            throw new IllegalArgumentException("Error: unauthorized");
        }
        return auth;
    }

    private GameData requireGame(Integer gameID) throws DataAccessException {
        if (gameID == null) {
            throw new IllegalArgumentException("Error: bad request");
        }
        GameData game = gameDAO.getGame(gameID);
        if (game == null) {
            throw new IllegalArgumentException("Error: bad request");
        }
        return game;
    }

    private ChessGame.TeamColor playerColor(String username, GameData game) {
        if (username.equals(game.whiteUsername())) {
            return ChessGame.TeamColor.WHITE;
        }
        if (username.equals(game.blackUsername())) {
            return ChessGame.TeamColor.BLACK;
        }
        return null;
    }

    private String connectNotification(String username, GameData game) {
        if (username.equals(game.whiteUsername())) {
            return username + " joined as white";
        }
        if (username.equals(game.blackUsername())) {
            return username + " joined as black";
        }
        return username + " joined as an observer";
    }

    private String moveNotification(String username, ChessMove move) {
        return username + " moved " + square(move.getStartPosition()) + " to " + square(move.getEndPosition());
    }

    private String statusNotification(GameData game, ChessGame chessGame) {
        ChessGame.TeamColor teamToMove = chessGame.getTeamTurn();
        String playerName = teamToMove == ChessGame.TeamColor.WHITE ? game.whiteUsername() : game.blackUsername();
        if (playerName == null) {
            playerName = teamToMove.toString().toLowerCase();
        }

        if (chessGame.isInCheckmate(teamToMove)) {
            return playerName + " is in checkmate";
        }
        if (chessGame.isInStalemate(teamToMove)) {
            return playerName + " is in stalemate";
        }
        if (chessGame.isInCheck(teamToMove)) {
            return playerName + " is in check";
        }
        return null;
    }

    private String square(ChessPosition position) {
        char file = (char) ('a' + position.getColumn() - 1);
        return "" + file + position.getRow();
    }

    private String errorText(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return "Error: unknown";
        }
        if (message.toLowerCase().contains("error")) {
            return message;
        }
        return "Error: " + message;
    }

    private void send(WsContext session, ServerMessage message) {
        try {
            session.send(serializer.toJson(message));
        } catch (Exception ignored) {
            connections.remove(session);
        }
    }

    private void broadcast(int gameID, ServerMessage message) {
        String json = serializer.toJson(message);
        for (WsContext session : connections.sessionsForGame(gameID)) {
            try {
                session.send(json);
            } catch (Exception ignored) {
                connections.remove(session);
            }
        }
    }

    private void broadcastExcept(int gameID, WsContext exclude, ServerMessage message) {
        String json = serializer.toJson(message);
        for (WsContext other : connections.sessionsForGame(gameID)) {
            if (!other.equals(exclude)) {
                try {
                    other.send(json);
                } catch (Exception ignored) {
                    connections.remove(other);
                }
            }
        }
    }
}
