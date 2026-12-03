package server;

import com.google.gson.Gson;
import io.javalin.Javalin;
import io.javalin.websocket.WsContext;
import websocket.commands.UserGameCommand;

/**
 * Registers the /ws endpoint and routes gameplay commands.
 * Command handling is filled in by later milestones.
 */
public class WebsocketHandler {
    private final ConnectionManager connections = new ConnectionManager();
    private final Gson serializer = new Gson();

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
            return;
        }

        switch (command.getCommandType()) {
            case CONNECT, MAKE_MOVE, LEAVE, RESIGN -> {
                // Implemented in later steps
            }
        }
    }
}
