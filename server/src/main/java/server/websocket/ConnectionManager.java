package server.websocket;

import com.google.gson.Gson;
import io.javalin.websocket.WsContext;
import websocket.messages.ServerMessage;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class ConnectionManager {
    private final ConcurrentHashMap<Integer, Set<WsContext>> connections = new ConcurrentHashMap<>();
    private final Gson gson = new Gson();

    public void add(int gameID, WsContext ctx) {
        connections.computeIfAbsent(gameID, k -> ConcurrentHashMap.newKeySet()).add(ctx);
    }

    public void remove(int gameID, WsContext ctx) {
        Set<WsContext> gameConnections = connections.get(gameID);
        if (gameConnections != null) {
            gameConnections.remove(ctx);
        }
    }

    public void removeFromAll(WsContext ctx) {
        for (Set<WsContext> gameConnections : connections.values()) {
            gameConnections.remove(ctx);
        }
    }

    public void sendTo(WsContext ctx, ServerMessage message) {
        if (ctx.session.isOpen()) {
            ctx.send(gson.toJson(message));
        }
    }

    public void broadcast(int gameID, WsContext excludeCtx, ServerMessage message) {
        Set<WsContext> gameConnections = connections.get(gameID);
        if (gameConnections == null) {
            return;
        }

        String json = gson.toJson(message);
        for (WsContext ctx : gameConnections) {
            if (!ctx.session.isOpen()) {
                gameConnections.remove(ctx);
            } else if (excludeCtx == null || !ctx.equals(excludeCtx)) {
                ctx.send(json);
            }

        }
    }
}