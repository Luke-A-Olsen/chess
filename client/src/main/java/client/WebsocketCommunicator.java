package client;

import chess.ChessGame;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import jakarta.websocket.ClientEndpointConfig;
import jakarta.websocket.CloseReason;
import jakarta.websocket.ContainerProvider;
import jakarta.websocket.Endpoint;
import jakarta.websocket.EndpointConfig;
import jakarta.websocket.Session;
import jakarta.websocket.WebSocketContainer;
import websocket.commands.UserGameCommand;
import websocket.messages.ErrorMessage;
import websocket.messages.LoadGameMessage;
import websocket.messages.NotificationMessage;
import websocket.messages.ServerMessage;

import java.io.IOException;
import java.net.URI;

public class WebsocketCommunicator extends Endpoint {
    private final ServerMessageObserver observer;
    private final Gson gson = new Gson();
    private Session session;

    public WebsocketCommunicator(String serverUrl, ServerMessageObserver observer) throws Exception {
        this.observer = observer;
        URI uri = toWebsocketUri(serverUrl);
        WebSocketContainer container = ContainerProvider.getWebSocketContainer();
        session = container.connectToServer(this, ClientEndpointConfig.Builder.create().build(), uri);
        session.addMessageHandler(String.class, this::onMessage);
    }

    @Override
    public void onOpen(Session session, EndpointConfig config) {
        this.session = session;
    }

    @Override
    public void onClose(Session session, CloseReason closeReason) {
        this.session = null;
    }

    @Override
    public void onError(Session session, Throwable thr) {
        observer.notify(new ErrorMessage("Error: " + thr.getMessage()));
    }

    public void send(UserGameCommand command) throws IOException {
        if (session == null || !session.isOpen()) {
            throw new IOException("WebSocket is not connected");
        }
        session.getBasicRemote().sendText(gson.toJson(command));
    }

    public void close() throws IOException {
        if (session != null && session.isOpen()) {
            session.close();
        }
        session = null;
    }

    private void onMessage(String messageJson) {
        try {
            observer.notify(parseServerMessage(messageJson));
        } catch (Exception ex) {
            observer.notify(new ErrorMessage("Error: failed to read server message"));
        }
    }

    private ServerMessage parseServerMessage(String messageJson) {
        JsonObject json = gson.fromJson(messageJson, JsonObject.class);
        ServerMessage.ServerMessageType type =
                ServerMessage.ServerMessageType.valueOf(json.get("serverMessageType").getAsString());
        return switch (type) {
            case LOAD_GAME -> new LoadGameMessage(gson.fromJson(json.get("game"), ChessGame.class));
            case ERROR -> gson.fromJson(messageJson, ErrorMessage.class);
            case NOTIFICATION -> gson.fromJson(messageJson, NotificationMessage.class);
        };
    }

    private static URI toWebsocketUri(String serverUrl) {
        String base = serverUrl.endsWith("/") ? serverUrl.substring(0, serverUrl.length() - 1) : serverUrl;
        if (base.startsWith("https://")) {
            base = "wss://" + base.substring("https://".length());
        } else if (base.startsWith("http://")) {
            base = "ws://" + base.substring("http://".length());
        } else if (!base.startsWith("ws://") && !base.startsWith("wss://")) {
            base = "ws://" + base;
        }
        return URI.create(base + "/ws");
    }
}
