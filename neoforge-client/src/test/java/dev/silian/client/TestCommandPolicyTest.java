package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

final class TestCommandPolicyTest {
    private static final TestCommandConfig ENABLED = new TestCommandConfig(true);
    private static final TestCommandConfig DISABLED = TestCommandConfig.disabled();

    private static final String[] ACCEPTED = {
        "summon minecraft:pig 0 64 0",
        "kill @e[type=minecraft:pig,limit=1]",
        "gamerule doDaylightCycle false",
        "difficulty peaceful",
        "time set day",
        "weather clear",
        "effect give @s minecraft:speed 10 1"
    };

    private static final String[] FORBIDDEN_FIRST_TOKENS = {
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
        "msg"
    };

    @Test
    void missingOrDisabledConfigFailsClosed() {
        assertAcceptFailure(DISABLED, true, true, "summon minecraft:pig ~ ~ ~", 403, "test_commands_disabled");
        assertAcceptFailure(null, true, true, "summon minecraft:pig ~ ~ ~", 403, "test_commands_disabled");
        // The config gate is evaluated before command validation, so a bad
        // command cannot be used to probe the disabled channel.
        assertAcceptFailure(DISABLED, true, true, "execute op @a", 403, "test_commands_disabled");
    }

    @Test
    void requiresAnIntegratedSingleplayerServer() {
        assertAcceptFailure(
                ENABLED, false, false, "summon minecraft:pig ~ ~ ~", 403, "test_commands_singleplayer_only");
        // A LAN-published integrated server reports singleplayer=true; that is
        // still allowed. A dedicated/multiplayer connection is not.
        assertAcceptFailure(
                ENABLED, false, true, "summon minecraft:pig ~ ~ ~", 403, "test_commands_singleplayer_only");
    }

    @Test
    void requiresCheatsOnTheSingleplayerWorld() {
        assertAcceptFailure(
                ENABLED, true, false, "summon minecraft:pig ~ ~ ~", 403, "test_commands_cheats_disabled");
    }

    @Test
    void acceptsEveryWhitelistedFirstToken() throws Exception {
        for (String command : ACCEPTED) {
            assertEquals(command, TestCommandPolicy.accept(ENABLED, true, true, command));
        }
        assertEquals("summon execute", TestCommandPolicy.validate("summon execute"));
        assertEquals("summon minecraft:pig", TestCommandPolicy.validate("   summon minecraft:pig   "));
    }

    @Test
    void rejectsEveryExplicitlyForbiddenFirstToken() {
        for (String firstToken : FORBIDDEN_FIRST_TOKENS) {
            assertValidateFailure(firstToken + " @s", 400, "command_not_allowed");
        }
        assertValidateFailure("execute as @a run summon minecraft:pig ~ ~ ~", 400, "command_not_allowed");
        assertTrue(TestCommandPolicy.FORBIDDEN_FIRST_TOKENS.contains("execute"));
        for (String firstToken : TestCommandPolicy.FORBIDDEN_FIRST_TOKENS) {
            assertFalse(TestCommandPolicy.ALLOWED_FIRST_TOKENS.contains(firstToken), firstToken);
        }
    }

    @Test
    void rejectsSlashPrefixAndUppercaseFirstToken() {
        assertValidateFailure("/summon minecraft:pig", 400, "command_not_allowed");
        assertValidateFailure("   /summon minecraft:pig", 400, "command_not_allowed");
        assertValidateFailure("SUMMON minecraft:pig", 400, "command_not_allowed");
        assertValidateFailure("Summon minecraft:pig", 400, "command_not_allowed");
    }

    @Test
    void rejectsNonPrintableAsciiAndControlCharacters() {
        String[] invalid = {
            "summon\nminecraft:pig",
            "summon\tminecraft:pig",
            "summon\rminecraft:pig",
            "summon minecraft:pig\u0000",
            "summon minecraft:pig\u0007",
            "summon minecraft:pig\u007F",
            "summon \uD83D\uDC37",
            "summon minecraft:pig\u00A0"
        };
        for (String command : invalid) {
            assertValidateFailure(command, 400, "invalid_command");
        }
    }

    @Test
    void rejectsEmptyBlankAndOverlongCommands() {
        assertValidateFailure("", 400, "invalid_command");
        assertValidateFailure("   ", 400, "invalid_command");
        assertValidateFailure(null, 400, "invalid_command");

        String maximum = "summon " + "a".repeat(249);
        assertEquals(256, maximum.length());
        try {
            assertEquals(maximum, TestCommandPolicy.validate(maximum));
        } catch (ClientException exception) {
            throw new AssertionError("256-character command must be accepted", exception);
        }
        assertValidateFailure("summon " + "a".repeat(250), 400, "invalid_command");
    }

    @Test
    void firstTokenIgnoresLeadingWhitespaceOnly() {
        assertEquals("summon", TestCommandPolicy.firstToken("   summon minecraft:pig"));
        assertEquals("summon", TestCommandPolicy.firstToken("summon"));
        assertEquals("", TestCommandPolicy.firstToken("   "));
    }

    @Test
    void allowedAndForbiddenSetsAreStaticAndDisjoint() {
        assertEquals(
                Set.of("summon", "kill", "gamerule", "difficulty", "time", "weather", "effect"),
                TestCommandPolicy.ALLOWED_FIRST_TOKENS);
        assertEquals(7, TestCommandPolicy.ALLOWED_FIRST_TOKENS.size());
        assertTrue(TestCommandPolicy.FORBIDDEN_FIRST_TOKENS.containsAll(Set.of(
                "op", "deop", "execute", "reload", "setblock", "tp", "give", "stop", "save", "ban", "whitelist")));
    }

    private static void assertAcceptFailure(
            TestCommandConfig config,
            boolean singleplayer,
            boolean allowCommands,
            String command,
            int status,
            String code) {
        ClientException exception = assertThrows(
                ClientException.class,
                () -> TestCommandPolicy.accept(config, singleplayer, allowCommands, command));
        assertEquals(status, exception.httpStatus());
        assertEquals(code, exception.code());
    }

    private static void assertValidateFailure(String command, int status, String code) {
        ClientException exception =
                assertThrows(ClientException.class, () -> TestCommandPolicy.validate(command));
        assertEquals(status, exception.httpStatus());
        assertEquals(code, exception.code());
    }
}
