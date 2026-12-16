package application.port;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the port-conflict presentation core (redesign plan §6 / §8 P6): the
 * feature flag, the verified-listening vs merely-configured vs unknown-external
 * classification, the same-field exclusion vs same-draft conflict, host/protocol
 * discriminators and the sanitized tooltip text.
 */
@DisplayName("PortConflictEvaluator (port-conflict presentation core)")
class PortConflictEvaluatorTest {

    private static final PortClaim.Module NODE = PortClaim.Module.NODE;
    private static final PortClaim.Module MARIADB = PortClaim.Module.MARIADB;
    private static final PortClaim.Module EXTERNAL = PortClaim.Module.EXTERNAL;
    private static final PortClaim.Protocol TCP = PortClaim.Protocol.TCP;
    private static final PortClaim.Protocol UDP = PortClaim.Protocol.UDP;
    private static final PortClaim.State LISTENING = PortClaim.State.LISTENING;
    private static final PortClaim.State CONFIGURED = PortClaim.State.CONFIGURED;
    private static final PortClaim.State UNKNOWN_EXTERNAL = PortClaim.State.UNKNOWN_EXTERNAL;
    private static final PortConflictEvaluator.Verdict VERIFIED = PortConflictEvaluator.Verdict.VERIFIED_LISTENING;
    private static final PortConflictEvaluator.Verdict CONFIGURED_ONLY = PortConflictEvaluator.Verdict.CONFIGURED_ONLY;
    private static final PortConflictEvaluator.Verdict UNKNOWN = PortConflictEvaluator.Verdict.UNKNOWN_EXTERNAL;
    private static final PortConflictEvaluator.Verdict NONE = PortConflictEvaluator.Verdict.NO_CONFLICT;

    private final PortConflictEvaluator on = new PortConflictEvaluator(PortConflictFeature.enabled());
    private final PortConflictEvaluator off = new PortConflictEvaluator(PortConflictFeature.disabled());

    private static PortClaim claim(PortClaim.Module module, String profile, String listener, int port,
                                   String host, PortClaim.Protocol protocol, boolean enabled, PortClaim.State state) {
        return new PortClaim(module, profile, listener, port, host, protocol, enabled, state);
    }

    private static PortClaim node(String profile, String listener, int port, String host, PortClaim.State state) {
        return claim(NODE, profile, listener, port, host, TCP, true, state);
    }

    @Test
    void featureDisabled_alwaysNoConflict_evenWithVerifiedListener() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", CONFIGURED);
        PortClaim other = node("b", "API.Port", 8125, "127.0.0.1", LISTENING);
        assertEquals(NONE, off.classify(target, List.of(other)).verdict());
        // The same scenario IS a conflict when the feature is enabled.
        assertEquals(VERIFIED, on.classify(target, List.of(other)).verdict());
    }

    @Test
    void verifiedListeningIsStruckThrough() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", CONFIGURED);
        PortClaim other = node("b", "API.Port", 8125, "127.0.0.1", LISTENING);
        PortConflictEvaluator.Result r = on.classify(target, List.of(other));
        assertEquals(VERIFIED, r.verdict());
        assertTrue(r.hasConflict());
    }

    @Test
    void configuredOnlyIsReportedSeparately() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", CONFIGURED);
        PortClaim other = node("b", "API.Port", 8125, "127.0.0.1", CONFIGURED);
        PortConflictEvaluator.Result r = on.classify(target, List.of(other));
        assertEquals(CONFIGURED_ONLY, r.verdict());
        assertTrue(r.reason().contains("configured"));
    }

    @Test
    void unknownExternalOwnerIsReported() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", CONFIGURED);
        PortClaim other = claim(EXTERNAL, null, null, 8125, "127.0.0.1", TCP, true, UNKNOWN_EXTERNAL);
        PortConflictEvaluator.Result r = on.classify(target, List.of(other));
        assertEquals(UNKNOWN, r.verdict());
        assertTrue(r.reason().contains("unknown external process"));
    }

    @Test
    void verifiedListeningWinsOverConfiguredAndUnknown() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", CONFIGURED);
        PortClaim configured = node("b", "API.Port", 8125, "127.0.0.1", CONFIGURED);
        PortClaim unknown = claim(EXTERNAL, null, null, 8125, "127.0.0.1", TCP, true, UNKNOWN_EXTERNAL);
        PortClaim listening = node("c", "API.Port", 8125, "127.0.0.1", LISTENING);
        assertEquals(VERIFIED, on.classify(target, List.of(configured, unknown, listening)).verdict());
    }

    @Test
    void twoEnabledListenersWithinSameDraftConflict() {
        // Same profile, DIFFERENT field: API.Port == P2P.Port in one draft.
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", LISTENING);
        PortClaim other = node("a", "P2P.Port", 8125, "127.0.0.1", LISTENING);
        assertEquals(VERIFIED, on.classify(target, List.of(other)).verdict());
    }

    @Test
    void exactSameFieldIsExcluded() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", LISTENING);
        PortClaim other = node("a", "API.Port", 8125, "127.0.0.1", LISTENING);
        assertEquals(NONE, on.classify(target, List.of(other)).verdict());
    }

    @Test
    void disabledListenerDoesNotClaimItsPort() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", LISTENING);
        PortClaim other = claim(NODE, "b", "WebSocket", 8125, "127.0.0.1", TCP, false, LISTENING);
        assertEquals(NONE, on.classify(target, List.of(other)).verdict());
    }

    @Test
    void crossNodeAndMariaDbCollisionsDetected() {
        PortClaim nodeTarget = node("a", "API.Port", 8125, "127.0.0.1", LISTENING);
        PortClaim mariadbOther = claim(MARIADB, "prod", "Instance", 8125, "127.0.0.1", TCP, true, LISTENING);
        assertEquals(VERIFIED, on.classify(nodeTarget, List.of(mariadbOther)).verdict());

        PortClaim mariadbTarget = claim(MARIADB, "prod", "Instance", 8125, "127.0.0.1", TCP, true, LISTENING);
        assertEquals(VERIFIED, on.classify(mariadbTarget, List.of(nodeTarget)).verdict());
    }

    @Test
    void wildcardBindIsCompatibleWithSpecificLocal() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", LISTENING);
        PortClaim wildcard = node("b", "API.Port", 8125, "0.0.0.0", LISTENING);
        assertEquals(VERIFIED, on.classify(target, List.of(wildcard)).verdict());
    }

    @Test
    void differentSpecificHostIsNotAConflict() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", LISTENING);
        PortClaim remote = node("b", "API.Port", 8125, "8.8.8.8", LISTENING);
        assertEquals(NONE, on.classify(target, List.of(remote)).verdict());
    }

    @Test
    void ipv4AndIpv6LoopbackAreCompatible_otherV6IsNot() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", LISTENING);
        assertEquals(PortConflictEvaluator.Verdict.UNCERTAIN,
                on.classify(target, List.of(node("b", "API.Port", 8125, "::1", LISTENING))).verdict());
        assertEquals(NONE, on.classify(target, List.of(node("b", "API.Port", 8125, "2001:db8::1", LISTENING))).verdict());
    }

    @Test
    void unknownBindAndDualStackDoNotClaimVerifiedConflict() {
        PortClaim target = node("a", "API.Port", 8125, "127.0.0.1", CONFIGURED);
        for (String host : List.of("", "::", "localhost")) {
            assertEquals(PortConflictEvaluator.Verdict.UNCERTAIN,
                    on.classify(target, List.of(node("b", "API.Port", 8125, host, LISTENING))).verdict());
        }
    }

    @Test
    void disabledTargetDoesNotReportConflict() {
        PortClaim target = claim(NODE, "a", "API.Port", 8125, "127.0.0.1", TCP, false, CONFIGURED);
        PortClaim other = node("b", "API.Port", 8125, "127.0.0.1", LISTENING);
        assertEquals(NONE, on.classify(target, List.of(other)).verdict());
    }

    @Test
    void protocolMismatchIsNotAConflict() {
        PortClaim target = claim(NODE, "a", "API.Port", 8125, "127.0.0.1", TCP, true, LISTENING);
        PortClaim other = claim(NODE, "b", "API.Port", 8125, "127.0.0.1", UDP, true, LISTENING);
        assertEquals(NONE, on.classify(target, List.of(other)).verdict());
    }

    @Test
    void invalidTargetPortKeepsNoConflictAndValidation() {
        PortClaim other = node("b", "API.Port", 8125, "127.0.0.1", LISTENING);
        assertEquals(NONE, on.classify(claim(NODE, "a", "API.Port", 0, "127.0.0.1", TCP, true, LISTENING), List.of(other)).verdict());
        assertEquals(NONE, on.classify(claim(NODE, "a", "API.Port", 99999, "127.0.0.1", TCP, true, LISTENING), List.of(other)).verdict());
        assertEquals(NONE, on.classify(null, List.of(other)).verdict());
    }

    @Test
    void tooltipReasonNamesTheOwnerAndCarriesNoSecrets() {
        PortClaim target = node("a", "API.Port", 3306, "127.0.0.1", CONFIGURED);
        PortClaim other = claim(MARIADB, "prod", "Instance", 3306, "127.0.0.1", TCP, true, LISTENING);
        String reason = on.classify(target, List.of(other)).reason();
        assertTrue(reason.contains("prod"), "tooltip must name the conflicting profile: " + reason);
        assertTrue(reason.contains("listening"), "tooltip must state verified listening: " + reason);
        assertFalse(reason.toLowerCase().contains("password"), "tooltip must not contain credentials: " + reason);
        assertFalse(reason.toLowerCase().contains("secret"), "tooltip must not contain credentials: " + reason);
    }
}