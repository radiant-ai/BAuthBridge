package fun.milkyway.bauthbridge.common;

import org.jetbrains.annotations.NotNull;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.UUID;

/**
 * Auth server to proxy messages. They travel on the authenticated player's own connection, so the proxy can check
 * that the sender is the auth server and that the UUID belongs to the connection that carried the message.
 */
public final class BridgeProtocol {

    public static final String CHANNEL = "milkyway:bauth";

    private static final byte VERSION = 1;
    private static final int LENGTH = 1 + 1 + Long.BYTES * 2;

    public enum Action {
        /** Logged in with a password or by a saved session. */
        LOGIN,
        /** Registered a new account: a first-time player. */
        REGISTER
    }

    public record AuthMessage(@NotNull Action action, @NotNull UUID playerId) {
    }

    private BridgeProtocol() {
    }

    public static byte @NotNull [] encode(@NotNull AuthMessage message) {
        return ByteBuffer.allocate(LENGTH)
                .put(VERSION)
                .put((byte) message.action().ordinal())
                .putLong(message.playerId().getMostSignificantBits())
                .putLong(message.playerId().getLeastSignificantBits())
                .array();
    }

    public static @NotNull Optional<AuthMessage> decode(byte @NotNull [] data) {
        if (data.length != LENGTH) {
            return Optional.empty();
        }
        var buffer = ByteBuffer.wrap(data);
        if (buffer.get() != VERSION) {
            return Optional.empty();
        }
        int actionIndex = buffer.get();
        var actions = Action.values();
        if (actionIndex < 0 || actionIndex >= actions.length) {
            return Optional.empty();
        }
        return Optional.of(new AuthMessage(actions[actionIndex], new UUID(buffer.getLong(), buffer.getLong())));
    }
}
