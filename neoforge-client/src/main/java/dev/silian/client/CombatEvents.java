package dev.silian.client;

import java.util.Optional;
import java.util.UUID;

/**
 * Control-event payloads published through the existing {@link EventJournal}.
 * The journal is the same bounded cursor queue used by chat; L1 polls it with
 * {@code GET /v1/events}. Events never carry coordinates, health, equipment or
 * positions.
 */
final class CombatEvents {
    static final String AUTO_RETALIATE = "combat_auto_retaliate";
    static final String KILLED_BY_PLAYER = "combat_killed_by_player";

    private CombatEvents() {}

    /**
     * One event per automatic duel token. The caller passes a fresh source per
     * started auto duel; {@link EventJournal} identity-dedupes a repeated offer
     * from the same token, so a retry inside one duel cannot double-publish.
     */
    static Optional<ChatEvent> autoRetaliate(
            EventJournal journal, Object duelToken, String senderName, UUID senderUuid) {
        if (journal == null || duelToken == null) {
            return Optional.empty();
        }
        String message = senderName == null || senderName.isBlank()
                ? "Auto-retaliating against an attacker"
                : "Auto-retaliating against " + senderName;
        return journal.offer(
                duelToken,
                AUTO_RETALIATE,
                senderName,
                senderUuid,
                message,
                null,
                null,
                false);
    }

    /**
     * One event per player death, so L1/L0 can decide whether to retaliate.
     * Production no longer auto-starts a revenge duel. The token is fresh per
     * death; the journal dedupes a repeated offer from the same token.
     */
    static Optional<ChatEvent> killedByPlayer(
            EventJournal journal, Object deathToken, String senderName, UUID senderUuid) {
        if (journal == null || deathToken == null) {
            return Optional.empty();
        }
        String message = senderName == null || senderName.isBlank()
                ? "Killed by a player"
                : "Killed by " + senderName;
        return journal.offer(
                deathToken,
                KILLED_BY_PLAYER,
                senderName,
                senderUuid,
                message,
                null,
                null,
                false);
    }
}
