package dev.silian.client;

import java.util.Locale;
import java.util.Set;

/**
 * Pure, fail-closed policy for the owner-authorized test-only command channel.
 *
 * <p>The command surface is an allowlist of seven first tokens. It is not
 * configurable: {@code test-commands.json} can only turn the channel on or off.
 * Rejecting {@code execute} (and every other non-allowlisted wrapper) is what
 * prevents a caller from smuggling an arbitrary command past the allowlist.
 * The explicit {@link #FORBIDDEN_FIRST_TOKENS} set is a second belt: even if a
 * future change accidentally widened {@link #ALLOWED_FIRST_TOKENS}, these
 * server/lifecycle commands would still be rejected.
 */
final class TestCommandPolicy {
    static final int MAX_COMMAND_LENGTH = 256;
    static final Set<String> ALLOWED_FIRST_TOKENS =
            Set.of("summon", "kill", "gamerule", "difficulty", "time", "weather", "effect");
    static final Set<String> FORBIDDEN_FIRST_TOKENS = Set.of(
            "op",
            "deop",
            "execute",
            "function",
            "reload",
            "datapack",
            "setblock",
            "fill",
            "tp",
            "teleport",
            "give",
            "clear",
            "loot",
            "data",
            "tag",
            "spreadplayers",
            "place",
            "stop",
            "save",
            "ban",
            "whitelist",
            "kick",
            "seed",
            "list",
            "me",
            "say",
            "tell",
            "msg");

    private TestCommandPolicy() {}

    /**
     * Validate a command and return its canonical form (leading/trailing ASCII
     * spaces removed). The returned string is what gets sent to the server.
     */
    static String validate(String command) throws ClientException {
        if (command == null || command.length() > MAX_COMMAND_LENGTH) {
            throw invalidCommand();
        }
        // Only printable ASCII is accepted. This rejects newlines, tabs, NUL,
        // other control characters and any non-ASCII lookalike whitespace.
        for (int index = 0; index < command.length(); index++) {
            char character = command.charAt(index);
            if (character < 0x20 || character > 0x7E) {
                throw invalidCommand();
            }
        }
        String canonical = command.strip();
        if (canonical.isEmpty()) {
            throw invalidCommand();
        }
        // A slash-prefixed command is rejected even after leading whitespace;
        // the client adds the slash itself.
        if (canonical.startsWith("/")) {
            throw commandNotAllowed();
        }
        String firstToken = firstToken(canonical);
        if (!firstToken.equals(firstToken.toLowerCase(Locale.ROOT))
                || !ALLOWED_FIRST_TOKENS.contains(firstToken)
                || FORBIDDEN_FIRST_TOKENS.contains(firstToken)) {
            throw commandNotAllowed();
        }
        return canonical;
    }

    /** First whitespace-delimited token, ignoring leading whitespace. */
    static String firstToken(String command) {
        String remaining = command.stripLeading();
        int end = 0;
        while (end < remaining.length() && !Character.isWhitespace(remaining.charAt(end))) {
            end++;
        }
        return remaining.substring(0, end);
    }

    /**
     * Full environment gate: enabled file, singleplayer integrated server (LAN
     * published still counts), cheats enabled, then command validation.
     */
    static String accept(
            TestCommandConfig config, boolean singleplayer, boolean allowCommands, String command)
            throws ClientException {
        if (config == null || !config.enabled()) {
            throw new ClientException(403, "test_commands_disabled", "Test commands are disabled");
        }
        if (!singleplayer) {
            throw new ClientException(
                    403, "test_commands_singleplayer_only", "Test commands require a singleplayer integrated server");
        }
        if (!allowCommands) {
            throw new ClientException(
                    403, "test_commands_cheats_disabled", "Test commands require cheats on the singleplayer world");
        }
        return validate(command);
    }

    private static ClientException invalidCommand() {
        return new ClientException(
                400,
                "invalid_command",
                "Test command must be 1 to 256 printable ASCII characters without control characters");
    }

    private static ClientException commandNotAllowed() {
        return new ClientException(
                400,
                "command_not_allowed",
                "Test command is not on the owner-authorized first-token allowlist");
    }
}
