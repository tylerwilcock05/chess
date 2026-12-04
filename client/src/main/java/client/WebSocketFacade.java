package client;

import chess.ChessMove;
import com.google.gson.Gson;
import jakarta.websocket.*;
import websocket.commands.*;
import websocket.messages.*;

import java.io.IOException;
import java.net.URI;

public class WebSocketFacade extends Endpoint {

    private final Session session;
    private final ServerMessageHandler messageHandler;
    private final Gson gson = new Gson();

    public WebSocketFacade(String url, ServerMessageHandler messageHandler) throws ResponseException {
        try {
            url = url.replace("http", "ws");
            URI socketURI = new URI(url + "/ws");
            this.messageHandler = messageHandler;
            WebSocketContainer container = ContainerProvider.getWebSocketContainer();
            this.session = container.connectToServer(this, socketURI);
            this.session.addMessageHandler(new MessageHandler.Whole<String>() {
                @Override
                public void onMessage(String message) {
                    try {
                        handleIncomingMessage(message);
                    } catch (Throwable t) {
                        t.printStackTrace();
                    }

                }
            });
        } catch (Exception e) {
            throw new ResponseException(500, e.getMessage());
        }
    }

    @Override
    public void onOpen(Session session, EndpointConfig endpointConfig) {
    }

    private void handleIncomingMessage(String json) {
        ServerMessage base = gson.fromJson(json, ServerMessage.class);
        ServerMessage.ServerMessageType type = base.getServerMessageType();

        if (type == ServerMessage.ServerMessageType.LOAD_GAME) {
            messageHandler.notify(gson.fromJson(json, LoadGameMessage.class));
        } else if (type == ServerMessage.ServerMessageType.ERROR) {
            messageHandler.notify(gson.fromJson(json, ErrorMessage.class));
        } else if (type == ServerMessage.ServerMessageType.NOTIFICATION) {
            messageHandler.notify(gson.fromJson(json, NotificationMessage.class));
        }
    }

    public void connect(String authToken, int gameID) throws ResponseException {
        sendCommand(new UserGameCommand(UserGameCommand.CommandType.CONNECT, authToken, gameID));
    }

    public void makeMove(String authToken, int gameID, ChessMove move) throws ResponseException {
        sendCommand(new MakeMoveCommand(authToken, gameID, move));
    }

    public void leave(String authToken, int gameID) throws ResponseException {
        sendCommand(new UserGameCommand(UserGameCommand.CommandType.LEAVE, authToken, gameID));
    }
    
    public void resign(String authToken, int gameID) throws ResponseException {
        sendCommand(new UserGameCommand(UserGameCommand.CommandType.RESIGN, authToken, gameID));
    }

    public void close() throws ResponseException {
        try {
            if (session != null && session.isOpen()) {
                session.close();
            }
        } catch (IOException e) {
            throw new ResponseException(500, e.getMessage());
        }
    }

    private void sendCommand(UserGameCommand command) throws ResponseException {
        try {
            if (this.session == null || !this.session.isOpen()) {
                throw new ResponseException(500, "No active WebSocket session");
            }
            this.session.getBasicRemote().sendText(gson.toJson(command));
        } catch (IOException e) {
            throw new ResponseException(500, e.getMessage());
        }
    }

}