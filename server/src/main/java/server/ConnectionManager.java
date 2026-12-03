package server;

import io.javalin.websocket.WsContext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks open WebSocket sessions by game and username.
 */
public class ConnectionManager {
    private final Map<WsContext, Connection> connectionsBySession = new ConcurrentHashMap<>();
    private final Map<Integer, Map<String, WsContext>> sessionsByGame = new ConcurrentHashMap<>();

    public void add(int gameID, String username, WsContext session) {
        remove(session);
        connectionsBySession.put(session, new Connection(gameID, username));
        sessionsByGame
                .computeIfAbsent(gameID, id -> new ConcurrentHashMap<>())
                .put(username, session);
    }

    public void remove(WsContext session) {
        Connection connection = connectionsBySession.remove(session);
        if (connection == null) {
            return;
        }
        Map<String, WsContext> gameSessions = sessionsByGame.get(connection.gameID());
        if (gameSessions != null) {
            gameSessions.remove(connection.username(), session);
            if (gameSessions.isEmpty()) {
                sessionsByGame.remove(connection.gameID(), gameSessions);
            }
        }
    }

    public Collection<WsContext> sessionsForGame(int gameID) {
        Map<String, WsContext> gameSessions = sessionsByGame.get(gameID);
        if (gameSessions == null) {
            return new ArrayList<>();
        }
        return new ArrayList<>(gameSessions.values());
    }

    public String username(WsContext session) {
        Connection connection = connectionsBySession.get(session);
        return connection == null ? null : connection.username();
    }

    public Integer gameID(WsContext session) {
        Connection connection = connectionsBySession.get(session);
        return connection == null ? null : connection.gameID();
    }

    private record Connection(int gameID, String username) {
    }
}
