package fun.milkyway.bauthbridge.proxy.routing;

public enum RouteKind {
    /** Just registered: first-join server, then its fallbacks. */
    FIRST_JOIN,
    /** Logged in: previous server (unless excluded), then its fallbacks. */
    RETURNING,
    /** Kicked from or lost a game server: that server's fallbacks, never the server itself. */
    LEFT_SERVER,
    /** Asked for a server (/lobby): that server, then its fallbacks. */
    REQUESTED
}
