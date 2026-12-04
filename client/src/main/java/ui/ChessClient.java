package ui;

import chess.*;
import client.*;
import model.*;
import websocket.messages.*;

import java.lang.reflect.Array;
import java.util.*;

public class ChessClient implements ServerMessageHandler {
    private final ServerFacade server;
    private final String serverUrl;
    private String authToken = null;
    private String currentUsername = null;
    private List<GameData> cachedGames = new ArrayList<>();

    private enum State {LOGGED_OUT, LOGGED_IN, IN_GAME}

    private State state = State.LOGGED_OUT;
    private WebSocketFacade ws = null;
    private ChessGame currentGame = null;
    private int currentGameID = -1;
    private ChessGame.TeamColor perspective = ChessGame.TeamColor.WHITE;
    private boolean awaitingResignConfirm = false;

    public ChessClient(String serverUrl) {
        this.serverUrl = serverUrl;
        this.server = new ServerFacade(serverUrl);
    }

    public String getStatePrompt() {
        if (state == State.LOGGED_OUT) {
            return "[LOGGED_OUT]";
        } else if (state == State.LOGGED_IN) {
            return "[LOGGED_IN]";
        } else {
            return "[IN_GAME]";
        }
    }

    public String eval(String input) {
        var tokens = input.trim().split("\\s+");
        if (tokens.length == 0 || tokens[0].isEmpty()) {
            return "";
        }

        var cmd = tokens[0].toLowerCase();
        var params = Arrays.copyOfRange(tokens, 1, tokens.length);

        if (state == State.LOGGED_OUT) {
            return evalPreLogin(cmd, params);
        } else if (state == State.LOGGED_IN) {
            return evalPostLogin(cmd, params);
        } else {
            return evalInGame(cmd, params);
        }
    }

    @Override
    public void notify(ServerMessage message) {
        if (message instanceof LoadGameMessage loadMsg) {
            this.currentGame = loadMsg.getGame();
            System.out.println();
            BoardRenderer.renderBoard(currentGame.getBoard(), perspective);
        } else if (message instanceof NotificationMessage notifMsg) {
            System.out.println("\n" + notifMsg.getMessage());
        } else if (message instanceof ErrorMessage errMsg) {
            System.out.println("\n" + errMsg.getErrorMessage());
        }
        System.out.print("\n" + getStatePrompt() + " >>> ");
    }

    private String evalPreLogin(String cmd, String[] params) {
        try {
            if (cmd.equals("login")) {
                return login(params);
            } else if (cmd.equals("register")) {
                return register(params);
            } else if (cmd.equals("help")) {
                return helpPreLogin();
            } else if (cmd.equals("quit")) {
                return "quit";
            }
            return "Unknown command. Type 'help' for list of commands.\n";
        } catch (ResponseException e) {
            return e.getMessage() + "\n";
        }
    }

    private String evalPostLogin(String cmd, String[] params) {
        try {
            if (cmd.equals("create")) {
                return createGame(params);
            } else if (cmd.equals("list")) {
                return listGames();
            } else if (cmd.equals("play")) {
                return playGame(params);
            } else if (cmd.equals("observe")) {
                return observeGame(params);
            } else if (cmd.equals("logout")) {
                return logout();
            } else if (cmd.equals("help")) {
                return helpPostLogin();
            } else if (cmd.equals("quit")) {
                return "quit";
            }
            return "Unkown command. Type 'help' for list of commands.\n";
        } catch (ResponseException e) {
            return e.getMessage() + "\n";
        }
    }

    private String evalInGame(String cmd, String[] params) {
        try {
            if (awaitingResignConfirm) {
                awaitingResignConfirm = false;
                if (cmd.equals("yes") || cmd.equals("y")) {
                    ws.resign(authToken, currentGameID);
                    return "";
                }
                return "Resign cancelled\n";
            }

            if (cmd.equals("help")) {
                return helpInGame();
            } else if (cmd.equals("redraw")) {
                return redrawBoard();
            } else if (cmd.equals("leave")) {
                return leaveGame();
            } else if (cmd.equals("move")) {
                return makeMove(params);
            } else if (cmd.equals("resign")) {
                awaitingResignConfirm = true;
                return "Are you sure you want to resign? (yes/no)\n";
            } else if (cmd.equals("highlight")) {
                return highlightMoves(params);
            }
            return "Unknown command. Type 'help' for list of commands.\n";
        } catch (ResponseException e) {
            return e.getMessage() + "\n";
        }
    }

    private String login(String[] params) throws ResponseException {
        if (params.length < 2) {
            return "Usage: login <username> <password>\n";
        }
        var auth = server.login(new UserData(params[0], params[1], null));
        this.authToken = auth.authToken();
        this.state = State.LOGGED_IN;
        return "Logged in as " + auth.username() + "\n";
    }

    private String register(String[] params) throws ResponseException {
        if (params.length < 3) {
            return "Usage: register <username> <password> <email>\n";
        }
        var auth = server.register(new UserData(params[0], params[1], params[2]));
        this.authToken = auth.authToken();
        this.state = State.LOGGED_IN;
        return "Logged in as " + auth.username() + "\n";
    }

    private String createGame(String[] params) throws ResponseException {
        if (params.length < 1) {
            return "Usage: create <name>\n";
        }
        String gameName = String.join(" ", params);
        server.createGame(authToken, new CreateGameRequest(gameName));
        return "Created game " + gameName + "\n";
    }

    private String listGames() throws ResponseException {
        var games = server.listGames(authToken);
        cachedGames = Arrays.asList(games);
        if (games.length == 0) {
            return "No games found\n";
        }
        var sb = new StringBuilder();
        for (int i = 0; i < games.length; i++) {
            var g = games[i];
            String white = (g.whiteUsername() != null) ? g.whiteUsername() : "<available>";
            String black = (g.blackUsername() != null) ? g.blackUsername() : "<available>";
            sb.append(i + 1).append(". ")
                    .append("Name: ").append(g.gameName())
                    .append(" | White: ").append(white)
                    .append(" | Black: ").append(black)
                    .append("\n");
        }
        return sb.toString();
    }

    private Integer getGameIDFromListNumber(String input) {
        int index;
        try {
            index = Integer.parseInt(input);
        } catch (NumberFormatException e) {
            return null;
        }
        if (index < 1 || index > cachedGames.size()) {
            return null;
        }
        return cachedGames.get(index - 1).gameID();
    }

    private String playGame(String[] params) throws ResponseException {
        if (params.length < 2) {
            return "Usage: play <id> [WHITE|BLACK]\n";
        }

        Integer gameID = getGameIDFromListNumber(params[0]);
        if (gameID == null) {
            return "Error: Invalid game number. Run 'list' to see available games.\n";
        }

        ChessGame.TeamColor color;
        if (params[1].equalsIgnoreCase("WHITE")) {
            color = ChessGame.TeamColor.WHITE;
        } else if (params[1].equalsIgnoreCase("BLACK")) {
            color = ChessGame.TeamColor.BLACK;
        } else {
            return "Error: Invalid color. Please choose WHITE or BLACK.\n";
        }

        server.joinGame(authToken, new JoinGameRequest(color, gameID));
        connectWebSocket(gameID, color);
        return "";
    }

    private String observeGame(String[] params) throws ResponseException {
        if (params.length < 1) {
            return "Usage: observe <number>\n";
        }
        Integer gameID = getGameIDFromListNumber(params[0]);
        if (gameID == null) {
            return "Error: Invalid game number. Run 'list' to see available games.\n";
        }
        connectWebSocket(gameID, ChessGame.TeamColor.WHITE);
        return "";
    }

    private void connectWebSocket(int gameID, ChessGame.TeamColor viewColor) throws ResponseException {
        ws = new WebSocketFacade(serverUrl, this);
        ws.connect(authToken, gameID);
        currentGameID = gameID;
        perspective = viewColor;
        state = State.IN_GAME;
    }

    private String logout() throws ResponseException {
        server.logout(authToken);
        this.authToken = null;
        this.state = State.LOGGED_OUT;
        return "Logged out.\n";
    }

    private String redrawBoard() {
        if (currentGame != null) {
            BoardRenderer.renderBoard(currentGame.getBoard(), perspective);
        }
        return "";
    }

    private String leaveGame() throws ResponseException {
        ws.leave(authToken, currentGameID);
        ws.close();
        ws = null;
        currentGame = null;
        currentGameID = -1;
        state = State.LOGGED_IN;
        return "Left the game\n";
    }

    private String makeMove(String[] params) throws ResponseException {
        if (params.length < 2 || params.length > 3) {
            return "Usage: move <from> <to> [q|r|b|n]\n";
        }
        ChessPosition from = parsePosition(params[0]);
        ChessPosition to = parsePosition(params[1]);
        if (from == null || to == null) {
            return "Error: invalid square. Use coordinates like e2 e4\n";
        }

        ChessPiece.PieceType promo = null;
        if (params.length == 3) {
            promo = parsePromotion(params[2]);
            if (promo == null) {
                return "Error: invalid promotion piece. use q, r, b or n\n";
            }
        }

        ws.makeMove(authToken, currentGameID, new ChessMove(from, to, promo));
        return "";
    }

    private String highlightMoves(String[] params) {
        if (params.length != 1) {
            return "Usage: highlight <square>\n";
        }
        if (currentGame == null) {
            return "No game loaded\n";
        }
        ChessPosition pos = parsePosition(params[0]);
        if (pos == null) {
            return "Error: invalid square. Use coordinates like e2\n";
        }

        Collection<ChessMove> moves = currentGame.validMoves(pos);
        List<ChessPosition> destinations = new ArrayList<>();
        if (moves != null) {
            for (ChessMove move : moves) {
                destinations.add(move.getEndPosition());
            }
        }
        BoardRenderer.renderBoard(currentGame.getBoard(), perspective, pos, destinations);
        return "";
    }

    private ChessPosition parsePosition(String input) {
        if (input == null || input.length() != 2) {
            return null;
        }
        char colChar = Character.toLowerCase(input.charAt(0));
        char rowChar = input.charAt(1);
        if (colChar < 'a' || colChar > 'h' || rowChar < '1' || rowChar > '8') {
            return null;
        }
        return new ChessPosition(rowChar - '0', colChar - 'a' + 1);
    }

    private ChessPiece.PieceType parsePromotion(String input) {
        String p = input.toLowerCase();
        if (p.equals("q") || p.equals("queen")) {
            return ChessPiece.PieceType.QUEEN;
        } else if (p.equals("r") || p.equals("rook")) {
            return ChessPiece.PieceType.ROOK;
        } else if (p.equals("b") || p.equals("bishop")) {
            return ChessPiece.PieceType.BISHOP;
        } else if (p.equals("n") || p.equals("knight")) {
            return ChessPiece.PieceType.KNIGHT;
        }
        return null;
    }

    private String helpInGame() {
        return "Commands:\n"
                + "redraw\n"
                + "leave\n"
                + "move <from> <to> [q|r|b|n]\n"
                + "resign\n"
                + "highlight <square>\n"
                + "help\n";
    }

    private String helpPreLogin() {
        return "Commands:\n"
                + "register <username> <password> <email>\n"
                + "login <username> <password>\n"
                + "help\n"
                + "quit\n";
    }

    private String helpPostLogin() {
        return "Commands:\n"
                + "create <name>\n"
                + "list\n"
                + "play <number> [WHITE|BLACK]\n"
                + "observe <number>\n"
                + "logout\n"
                + "help\n"
                + "quit\n";
    }

}