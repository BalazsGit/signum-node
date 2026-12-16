package application.port;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared, read-only port-conflict presentation evaluator (redesign plan §6.2).
 *
 * <p>Given the port field being edited (the {@link PortClaim} target) and the set of other
 * known claims, it classifies the outcome into a presentation {@link Verdict}:
 * <ul>
 *   <li>{@link Verdict#VERIFIED_LISTENING} - a verified current conflicting listener; the UI
 *       strikes through the port number.</li>
 *   <li>{@link Verdict#UNKNOWN_EXTERNAL} - the port is occupied but no Signum profile is
 *       verified to own it ("unknown external process").</li>
 *   <li>{@link Verdict#CONFIGURED_ONLY} - only stopped profiles configure the same port
 *       (a potential conflict, not a current one).</li>
 *   <li>{@link Verdict#NO_CONFLICT}.</li>
 * </ul>
 *
 * <p>Verdict precedence is {@code VERIFIED_LISTENING} &gt; {@code UNKNOWN_EXTERNAL} &gt;
 * {@code UNCERTAIN} &gt; {@code CONFIGURED_ONLY}. A claim is counted only when it is enabled, on the same protocol,
 * the same port and a compatible bind host; the exact current profile/field is excluded while
 * a <b>different</b> field of the same profile (two enabled listeners in one draft) is still
 * compared. Address-family and bind uncertainty must not be reported as a verified conflict.
 *
 * <p>Pure and read-only: no I/O, no Swing, no DNS lookups, no socket binding. It reuses the
 * caller's ownership evidence (Node running state, MariaDB instance identity) injected as
 * {@link PortClaim}s, and never mutates or authorizes anything. Feature-gated by
 * {@link PortConflictFeature}: when disabled, the outcome is always {@link Verdict#NO_CONFLICT}
 * so the wizard behaves exactly as before (plan §6.1).
 *
 * @see PortClaim
 * @see PortConflictFeature
 */
public final class PortConflictEvaluator {

    /** The presentation verdict for the port field being edited. */
    public enum Verdict {
        /** A verified current conflicting listener - strike through the port. */
        VERIFIED_LISTENING,
        /** The port is occupied but no Signum profile is verified to own it. */
        UNKNOWN_EXTERNAL,
        /** The addresses may overlap, but the available evidence is insufficient. */
        UNCERTAIN,
        /** Only stopped profiles configure the same port. */
        CONFIGURED_ONLY,
        /** No conflict. */
        NO_CONFLICT
    }

    /**
     * The immutable outcome of a classification.
     *
     * @param verdict   the presentation verdict (never null)
     * @param conflicts the conflicting claims backing the verdict (never null; may be empty)
     * @param reason    a sanitized, human-readable explanation for the tooltip (never null;
     *                  no credentials)
     */
    public record Result(Verdict verdict, List<PortClaim> conflicts, String reason) {
        public Result {
            if (verdict == null) {
                throw new IllegalArgumentException("Result.verdict must not be null");
            }
            conflicts = conflicts == null ? List.of() : List.copyOf(conflicts);
        }

        /** @return true when the outcome is any kind of conflict */
        public boolean hasConflict() {
            return verdict != Verdict.NO_CONFLICT;
        }

        /** @return the empty no-conflict outcome */
        public static Result none() {
            return new Result(Verdict.NO_CONFLICT, List.of(), "");
        }
    }

    private final PortConflictFeature feature;

    /**
     * @param feature the feature flag; a {@code null} flag means the default (enabled)
     */
    public PortConflictEvaluator(PortConflictFeature feature) {
        this.feature = feature == null ? new PortConflictFeature() : feature;
    }

    /**
     * @param target the port field being edited (the claim under inspection; may be null/invalid
     *               while the user is typing, in which case the outcome is no-conflict and the
     *               existing validation applies)
     * @param others the other known claims to compare against (may be null/empty)
     * @return the classification (never null)
     */
    public Result classify(PortClaim target, List<PortClaim> others) {
        if (!feature.isEnabled()) {
            return Result.none();
        }
        if (target == null || !target.enabled() || target.port() < 1 || target.port() > 65535) {
            return Result.none();
        }
        List<PortClaim> conflicts = new ArrayList<>();
        List<PortClaim> uncertain = new ArrayList<>();
        List<PortClaim> candidates = others == null ? List.of() : others;
        for (PortClaim other : candidates) {
            if (other == null || other == target) {
                continue;
            }
            if (isSameExactField(target, other)) {
                continue;
            }
            if (!other.enabled()) {
                continue;
            }
            if (other.protocol() != target.protocol()) {
                continue;
            }
            if (other.port() != target.port()) {
                continue;
            }
            HostOverlap overlap = hostOverlap(target.host(), other.host());
            if (overlap == HostOverlap.NONE) {
                continue;
            }
            (overlap == HostOverlap.CONFIRMED ? conflicts : uncertain).add(other);
        }
        if (conflicts.stream().anyMatch(c -> c.state() == PortClaim.State.LISTENING)) {
            return new Result(Verdict.VERIFIED_LISTENING, conflicts, reason(Verdict.VERIFIED_LISTENING, conflicts));
        }
        if (conflicts.stream().anyMatch(c -> c.state() == PortClaim.State.UNKNOWN_EXTERNAL)) {
            return new Result(Verdict.UNKNOWN_EXTERNAL, conflicts, reason(Verdict.UNKNOWN_EXTERNAL, conflicts));
        }
        if (!uncertain.isEmpty()) {
            List<PortClaim> potential = new ArrayList<>(conflicts);
            potential.addAll(uncertain);
            return new Result(Verdict.UNCERTAIN, potential,
                    "Port addresses may overlap, but the bind or address-family details are unknown");
        }
        if (conflicts.isEmpty()) {
            return Result.none();
        }
        return new Result(Verdict.CONFIGURED_ONLY, conflicts, reason(Verdict.CONFIGURED_ONLY, conflicts));
    }

    /**
     * The exact current profile/field is excluded, but a different field in the same profile
     * (two enabled listeners in one draft) is still compared.
     */
    private static boolean isSameExactField(PortClaim a, PortClaim b) {
        return a.module() == b.module()
                && same(a.profile(), b.profile())
                && same(a.listener(), b.listener());
    }

    private static boolean same(Object a, Object b) {
        return a == null ? b == null : a.equals(b);
    }

    /** Distinguishes proven overlap from uncertain address-family or bind information. */
    private enum HostOverlap { CONFIRMED, UNCERTAIN, NONE }

    private static HostOverlap hostOverlap(String a, String b) {
        String na = normalizeHost(a);
        String nb = normalizeHost(b);
        if (na.isEmpty() || nb.isEmpty()) {
            return HostOverlap.UNCERTAIN;
        }
        if (na.equals("localhost") && nb.equals("localhost")) {
            return HostOverlap.UNCERTAIN;
        }
        if (na.equals(nb)) {
            return HostOverlap.CONFIRMED;
        }
        if (isLoopback(na) && isLoopback(nb)) {
            return HostOverlap.UNCERTAIN;
        }
        if (isWildcard(na) || isWildcard(nb)) {
            String wildcard = isWildcard(na) ? na : nb;
            String other = isWildcard(na) ? nb : na;
            if (wildcard.equals("0.0.0.0") && other.equals("127.0.0.1")) {
                return HostOverlap.CONFIRMED;
            }
            if (wildcard.equals("::") && other.equals("::1")) {
                return HostOverlap.CONFIRMED;
            }
            return HostOverlap.UNCERTAIN;
        }
        return HostOverlap.NONE;
    }

    private static String normalizeHost(String host) {
        if (host == null) {
            return "";
        }
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.startsWith("[")) {
            int close = h.indexOf(']');
            if (close > 0) {
                h = h.substring(1, close);
            }
        }
        return h;
    }

    private static boolean isLoopback(String h) {
        return h.equals("localhost") || h.equals("127.0.0.1") || h.equals("::1");
    }

    private static boolean isWildcard(String h) {
        return h.equals("0.0.0.0") || h.equals("*") || h.equals("::");
    }

    private static String reason(Verdict verdict, List<PortClaim> conflicts) {
        if (verdict == Verdict.VERIFIED_LISTENING) {
            return joining(conflicts, PortClaim.State.LISTENING, " is listening");
        }
        if (verdict == Verdict.UNKNOWN_EXTERNAL) {
            return "port is occupied by an unknown external process";
        }
        if (verdict == Verdict.CONFIGURED_ONLY) {
            return joining(conflicts, PortClaim.State.CONFIGURED, " is configured (not running)");
        }
        return "";
    }

    private static String joining(List<PortClaim> conflicts, PortClaim.State state, String verb) {
        StringBuilder sb = new StringBuilder();
        for (PortClaim c : conflicts) {
            if (c.state() != state) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(owner(c)).append(verb).append(describe(c));
        }
        return sb.toString();
    }

    private static String owner(PortClaim c) {
        String module = c.module().name().toLowerCase(Locale.ROOT);
        return c.profile() == null ? module : module + " profile '" + c.profile() + "'";
    }

    private static String describe(PortClaim c) {
        return c.listener() == null ? "" : " (" + c.listener() + ")";
    }
}