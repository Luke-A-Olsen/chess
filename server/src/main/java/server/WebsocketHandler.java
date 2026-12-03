package server;

import com.google.gson.Gson;
import dataaccess.AuthDAO;
import dataaccess.DataAccessException;
import dataaccess.GameDAO;
import io.javalin.Javalin;
import io.javalin.websocket.WsContext;
import model.AuthData;
import model.GameData;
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
            ws.onConnect(ctx -> {
            });
            ws.onClose(this::onClose);
            ws.onMessage(ctx -> onMessage(ctx, ctx.message()));
        });
    }

    public ConnectionManager connections() {
        return connections;
    }

    private void onClose(WsContext session) {
        connections.remove(session);
    }

    private void onMessage(WsContext session, String messageJson) {
        UserGameCommand command = serializer.fromJson(messageJson, UserGameCommand.class);
        if (command == null || command.getCommandType() == null) {
            send(session, new ErrorMessage("Error: invalid command"));
            return;
        }

        switch (command.getCommandType()) {
            case CONNECT -> connect(session, command);
            case MAKE_MOVE, LEAVE, RESIGN -> {
                // Implemented in later steps
            }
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

    private String connectNotification(String username, GameData game) {
        if (username.equals(game.whiteUsername())) {
            return username + " joined as white";
        }
        if (username.equals(game.blackUsername())) {
            return username + " joined as black";
        }
        return username + " joined as an observer";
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
        session.send(serializer.toJson(message));
    }

    private void broadcastExcept(int gameID, WsContext exclude, ServerMessage message) {
        String json = serializer.toJson(message);
        for (WsContext other : connections.sessionsForGame(gameID)) {
            if (!other.equals(exclude)) {
                other.send(json);
            }
        }
    }
}
