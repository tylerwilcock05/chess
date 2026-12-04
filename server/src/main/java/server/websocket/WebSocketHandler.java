package server.websocket;

import chess.*;
import com.google.gson.Gson;
import dataaccess.*;
import io.javalin.websocket.*;
import model.*;
import websocket.commands.*;
import websocket.messages.*;

public class WebSocketHandler {
    private final ConnectionManager connections = new ConnectionManager();
    private final AuthDAO authDAO;
    private final GameDAO gameDAO;
    private final Gson gson = new Gson();

    public WebSocketHandler(AuthDAO authDAO, GameDAO gameDAO) {
        this.authDAO = authDAO;
        this.gameDAO = gameDAO;
    }

    public void handleClose(WsCloseContext ctx) {
        connections.removeFromAll(ctx);
    }

    public void handleMessage(WsMessageContext ctx) {
        try {
            UserGameCommand cmd = gson.fromJson(ctx.message(), UserGameCommand.class);
            if (cmd == null || cmd.getAuthToken() == null || cmd.getGameID() == null) {
                connections.sendTo(ctx, new ErrorMessage("Error: invalid command"));
                return;
            }

            AuthData authData = authDAO.getAuth(cmd.getAuthToken());
            if (authData == null) {
                connections.sendTo(ctx, new ErrorMessage("Error: unauthorized"));
                return;
            }

            GameData gameData = gameDAO.getGame(cmd.getGameID());
            if (gameData == null) {
                connections.sendTo(ctx, new ErrorMessage("Error: game not found"));
                return;
            }

            UserGameCommand.CommandType type = cmd.getCommandType();
            if (type == UserGameCommand.CommandType.CONNECT) {
                handleConnect(ctx, authData, gameData);
            } else if (type == UserGameCommand.CommandType.MAKE_MOVE) {
                MakeMoveCommand moveCmd = gson.fromJson(ctx.message(), MakeMoveCommand.class);
                handleMakeMove(ctx, authData, gameData, moveCmd.getMove());
            } else if (type == UserGameCommand.CommandType.LEAVE) {
                handleLeave(ctx, authData, gameData);
            } else if (type == UserGameCommand.CommandType.RESIGN) {
                handleResign(ctx, authData, gameData);
            }
        } catch (Exception e) {
            connections.sendTo(ctx, new ErrorMessage("Error: " + e.getMessage()));
        }
    }

    private ChessGame.TeamColor getPlayerColor(String username, GameData gameData) {
        if (username.equals(gameData.whiteUsername())) {
            return ChessGame.TeamColor.WHITE;
        } else if (username.equals(gameData.blackUsername())) {
            return ChessGame.TeamColor.BLACK;
        }
        return null;
    }

    private void handleConnect(WsMessageContext ctx, AuthData authData, GameData gameData) {
        connections.add(gameData.gameID(), ctx);
        connections.sendTo(ctx, new LoadGameMessage(gameData.game()));
        ChessGame.TeamColor color = getPlayerColor(authData.username(), gameData);
        String role = (color != null) ? color.toString() : "observer";
        String msg = authData.username() + " joined the game as " + role;
        connections.broadcast(gameData.gameID(), ctx, new NotificationMessage(msg));
    }

    private void handleMakeMove(WsMessageContext ctx, AuthData authData, GameData gameData, ChessMove move) throws DataAccessException {
        ChessGame game = gameData.game();
        if (game.isGameOver()) {
            connections.sendTo(ctx, new ErrorMessage("Error: game is already over"));
            return;
        }

        ChessGame.TeamColor playerColor = getPlayerColor(authData.username(), gameData);
        if (playerColor == null || playerColor != game.getTeamTurn()) {
            connections.sendTo(ctx, new ErrorMessage("Error: not your turn"));
            return;
        }
        if (move == null) {
            connections.sendTo(ctx, new ErrorMessage("Error: invalid move"));
            return;
        }

        try {
            game.makeMove(move);
        } catch (InvalidMoveException e) {
            connections.sendTo(ctx, new ErrorMessage("Error: invalid move"));
            return;
        }

        ChessGame.TeamColor opponent = (playerColor == ChessGame.TeamColor.WHITE) ? ChessGame.TeamColor.BLACK : ChessGame.TeamColor.WHITE;
        String statusMsg = checkGameStatus(game, opponent);

        gameDAO.updateGame(gameData);
        connections.broadcast(gameData.gameID(), null, new LoadGameMessage(game));

        String moveMsg = authData.username() + " moved " + formatPos(move.getStartPosition()) + " to " + formatPos(move.getEndPosition());
        connections.broadcast(gameData.gameID(), ctx, new NotificationMessage(moveMsg));

        if (statusMsg != null) {
            connections.broadcast(gameData.gameID(), null, new NotificationMessage(statusMsg));
        }
    }

    private void handleLeave(WsMessageContext ctx, AuthData authData, GameData gameData) throws DataAccessException {
        ChessGame.TeamColor playerColor = getPlayerColor(authData.username(), gameData);
        if (playerColor == ChessGame.TeamColor.WHITE) {
            gameDAO.updateGame(gameData.withWhiteUsername(null));
        } else if (playerColor == ChessGame.TeamColor.BLACK) {
            gameDAO.updateGame(gameData.withBlackUsername(null));
        }

        connections.remove(gameData.gameID(), ctx);
        String msg = authData.username() + " left the game";
        connections.broadcast(gameData.gameID(), ctx, new NotificationMessage(msg));
    }

    private void handleResign(WsMessageContext ctx, AuthData authData, GameData gameData) throws DataAccessException {
        ChessGame.TeamColor playerColor = getPlayerColor(authData.username(), gameData);
        if (playerColor == null) {
            connections.sendTo(ctx, new ErrorMessage("Error: observers cannot resign"));
            return;
        }
        if (gameData.game().isGameOver()) {
            connections.sendTo(ctx, new ErrorMessage("Error: game is already over"));
            return;
        }

        gameData.game().setGameOver(true);
        gameDAO.updateGame(gameData);

        String msg = authData.username() + " resigned the game";
        connections.broadcast(gameData.gameID(), null, new NotificationMessage(msg));
    }

    private String checkGameStatus(ChessGame game, ChessGame.TeamColor opponent) {
        if (game.isInCheckmate(opponent)) {
            game.setGameOver(true);
            return opponent + " is in checkmate!";
        } else if (game.isInStalemate(opponent)) {
            game.setGameOver(true);
            return opponent + " is in stalemate!";
        } else if (game.isInCheck(opponent)) {
            return opponent + " is in check.";
        }
        return null;
    }

    private String formatPos(ChessPosition pos) {
        char col = (char) ('a' + pos.getColumn() - 1);
        return "" + col + pos.getRow();
    }
}