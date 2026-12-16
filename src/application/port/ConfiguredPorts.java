package application.port;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.profile.EffectiveNodeProps;
import application.module.node.props.CaselessProperties;
import application.module.node.props.Prop;
import application.module.node.props.Props;
import application.utils.io.PathUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A read-only, refreshable source of the port declarations carried by the
 * application's profiles (follow-up plan §C, "Configured-port index").
 *
 * <p>The snapshot answers one question for the presentation layer:
 * <b>which other profiles configure a given port</b>. It is deliberately
 * separate from runtime conflict arbitration ({@link PortConflictEvaluator}
 * classifies actual listener conflicts) — a configured port is NOT a
 * currently occupied port, and this index never changes validation,
 * reservation or start-time enforcement.
 * </p>
 *
 * <p>Sources (all read-only, never modified):
 * <ul>
 * <li>Node profiles: the effective configuration
 *     ({@link EffectiveNodeProps#loadEffective} — the single loading path:
 *     hardcoded {@link Props} defaults, the shared {@code default.properties}
 *     layer and the per-profile overrides) for the listeners
 *     {@code API.Port} (enabled by {@code API.Server}), {@code P2P.Port} and
 *     {@code API.WebSocketPort} (enabled by {@code API.WebSocketEnable});
 *     the bound address comes from {@code API.Listen} when it is known;</li>
 * <li>MariaDB profiles: the saved instance configuration
 *     ({@code database/MariaDB/<name>/my.ini}, the {@code port} key of the
 *     {@code [mysqld]} section).</li>
 * </ul>
 *
 * <p>Completeness: a source that cannot be read (missing profile list,
 * unreadable or invalid file, an out-of-range port) marks the snapshot
 * INCOMPLETE. An incomplete snapshot must be presented as "could not fully
 * verify" — never as "no other profile configures this port" (a read error
 * is not an empty state).
 * </p>
 */
public final class ConfiguredPorts {

    private ConfiguredPorts() {
        // static utility
    }

    /**
     * The single background thread that loads the production snapshot — file
     * I/O never runs on the event dispatch thread.
     */
    private static final java.util.concurrent.ExecutorService REFRESH_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "configured-ports-refresh");
                thread.setDaemon(true);
                return thread;
            });

    /** Monotonic request id; only the newest refresh may deliver its result. */
    private static final java.util.concurrent.atomic.AtomicLong SEQUENCE =
            new java.util.concurrent.atomic.AtomicLong();

    /**
     * Loads the production snapshot off the event dispatch thread and delivers
     * it on the event dispatch thread. Requests are serialized and only the
     * most recent one delivers a result — a stale (superseded) snapshot is
     * discarded, never applied to a component that is about to be refreshed
     * with a newer one.
     *
     * @param onSnapshot the EDT callback receiving the snapshot (never null)
     * @throws NullPointerException if {@code onSnapshot} is null
     */
    public static void refreshAsync(java.util.function.Consumer<Snapshot> onSnapshot) {
        if (onSnapshot == null) {
            throw new NullPointerException("onSnapshot must not be null");
        }
        long request = SEQUENCE.incrementAndGet();
        REFRESH_EXECUTOR.execute(() -> {
            Snapshot snapshot;
            try {
                snapshot = production();
            } catch (RuntimeException unexpected) {
                // A load that fails as a whole is an incomplete source, never
                // an empty one.
                snapshot = new Snapshot(Map.of(), true);
            }
            if (request == SEQUENCE.get()) {
                final Snapshot delivered = snapshot;
                javax.swing.SwingUtilities.invokeLater(() -> onSnapshot.accept(delivered));
            }
        });
    }

    /**
     * One configured port declaration (an owner) observed in a profile's
     * saved configuration.
     *
     * @param module   the owning module (never null)
     * @param profile  the profile name (never blank for module profiles)
     * @param listener the listener/field name ({@code "API.Port"},
     *                 {@code "P2P.Port"}, {@code "API.WebSocketPort"} or
     *                 {@code "Instance"} for a MariaDB instance)
     * @param port     the configured TCP port (1..65535)
     * @param enabled  whether the listener is enabled in the profile; a
     *                 disabled listener does not claim its port and is
     *                 excluded from the ownership result
     * @param host     the bound address for Node listeners
     *                 ({@code null}/blank when the source does not record one)
     */
    public record Owner(PortClaim.Module module, String profile, String listener,
            int port, boolean enabled, String host) {

        /** @return the human label used in tooltips, e.g. {@code Node profile 'alpha' (API port)} */
        public String label() {
            return switch (module) {
                case NODE -> "Node profile '" + profile + "' (" + listener.toLowerCase(Locale.ROOT) + ")";
                case MARIADB -> "MariaDB profile '" + profile + "' (instance port)";
                default -> profile;
            };
        }
    }

    /**
     * An immutable point-in-time view of the port declarations.
     *
     * @param ownersByPort a port to the profiles that configure it
     *                     (never null; an empty map when no source could be read)
     * @param incomplete   whether at least one source failed to read (a
     *                     {@code true} snapshot must be presented as
     *                     "could not fully verify", never as "no owner")
     */
    public record Snapshot(Map<Integer, List<Owner>> ownersByPort, boolean incomplete) {

        public Snapshot {
            Map<Integer, List<Owner>> copy = new LinkedHashMap<>();
            if (ownersByPort != null) {
                for (Map.Entry<Integer, List<Owner>> entry : ownersByPort.entrySet()) {
                    copy.put(entry.getKey(), List.copyOf(entry.getValue()));
                }
            }
            ownersByPort = Map.copyOf(copy);
        }

        /**
         * The profiles configuring the given port, excluding the profile the
         * caller is editing (it is never presented to the user as an owner of
         * its own value).
         *
         * @param port           the port to look up (1..65535)
         * @param currentProfile the profile being edited (may be {@code null});
         *                       only this profile is excluded — every other
         *                       known owner is preserved for the tooltip
         * @return the owners (never null; empty when none)
         */
        public List<Owner> ownersOf(int port, String currentProfile) {
            List<Owner> all = ownersByPort.getOrDefault(port, List.of());
            if (currentProfile == null || currentProfile.isBlank()) {
                return all;
            }
            String current = currentProfile.trim();
            List<Owner> others = new ArrayList<>(all.size());
            for (Owner owner : all) {
                if (!current.equalsIgnoreCase(owner.profile())) {
                    others.add(owner);
                }
            }
            return List.copyOf(others);
        }

        /** @return {@code true} when a source failed to read and the view may be partial */
        public boolean isIncomplete() {
            return incomplete;
        }
    }

    /**
     * Scans the production sources (the Node profile tree and the MariaDB
     * profile tree) and returns the snapshot. Synchronous file I/O — call off
     * the event dispatch thread. A source failure is reported through the
     * snapshot's completeness flag, never swallowed and never presented as an
     * empty result.
     *
     * @return the snapshot (never null)
     */
    public static Snapshot production() {
        Map<Integer, List<Owner>> owners = new LinkedHashMap<>();
        boolean incomplete = false;
        incomplete |= scanSource(owners, PortClaim.Module.NODE, nodeProfileClaims());
        incomplete |= scanSource(owners, PortClaim.Module.MARIADB, mariadbProfileClaims());
        return new Snapshot(owners, incomplete);
    }

    /**
     * Builds the snapshot from already-collected claim sources (the
     * presentation tests drive this with sandbox trees instead of the real
     * {@code conf}/{@code database} areas; the production entry point above
     * collects the claims itself).
     *
     * @param nodeSources    the (profile → its port claims) source for the Node
     *                      module ({@code null} = the source could not be read)
     * @param mariadbSources the (profile → its port claims) source for the
     *                      MariaDB module ({@code null} = the source could not
     *                      be read)
     * @return the snapshot (never null)
     */
    public static Snapshot fromSources(Map<String, List<PortClaim>> nodeSources,
            Map<String, List<PortClaim>> mariadbSources) {
        Map<Integer, List<Owner>> owners = new LinkedHashMap<>();
        boolean incomplete = nodeSources == null || mariadbSources == null;
        incomplete |= scanSource(owners, PortClaim.Module.NODE, nodeSources);
        incomplete |= scanSource(owners, PortClaim.Module.MARIADB, mariadbSources);
        return new Snapshot(owners, incomplete);
    }

    /**
     * Merges one module's claims into the owner map, keeping the disabled
     * (still configured) entries so the tooltip can distinguish them and
     * skipping out-of-range ports as read failures.
     *
     * @return {@code true} when the source contained a malformed (out-of-range)
     *         port or was missing entirely
     */
    private static boolean scanSource(Map<Integer, List<Owner>> owners, PortClaim.Module module,
            Map<String, List<PortClaim>> sources) {
        if (sources == null) {
            return true;
        }
        boolean incomplete = false;
        for (Map.Entry<String, List<PortClaim>> entry : sources.entrySet()) {
            for (PortClaim claim : entry.getValue()) {
                if (claim.port() < 1 || claim.port() > 65535) {
                    // A malformed declaration is a failed read, never an absent one.
                    incomplete = true;
                    continue;
                }
                Owner owner = new Owner(module, entry.getKey(), claim.listener(),
                        claim.port(), claim.enabled(), claim.host());
                owners.computeIfAbsent(claim.port(), p -> new ArrayList<>()).add(owner);
            }
        }
        return incomplete;
    }

    // ── Production sources ───────────────────────────────────────────────────

    /**
     * The Node module's port declarations: every discovered profile with its
     * effective listener configuration (the single loading path,
     * {@link EffectiveNodeProps#loadEffective}). A single unreadable profile
     * makes the whole source incomplete ({@code null}) — a partial read is
     * never presented as a complete one.
     */
    static Map<String, List<PortClaim>> nodeProfileClaims() {
        List<String> profiles;
        try {
            profiles = application.module.node.profile.NodeProfileRepository.discoverProfileNames();
        } catch (RuntimeException ex) {
            return null; // the profile list itself is a failed read
        }
        Map<String, List<PortClaim>> result = new LinkedHashMap<>();
        boolean complete = true;
        for (String profile : profiles) {
            try {
                result.put(profile, nodeClaimsFor(profile));
            } catch (RuntimeException ex) {
                complete = false; // an unreadable profile poisons the whole source
            }
        }
        return complete ? result : null;
    }

    /** The effective listener claims of one Node profile (SSOT loading path). */
    static List<PortClaim> nodeClaimsFor(String profile) {
        CaselessProperties effective = EffectiveNodeProps.loadEffective(
                application.module.node.profile.NodeProfile.CONF_ROOT, profile);
        String apiListen = effective.getProperty(Props.API_LISTEN.getName());
        String host = (apiListen == null || apiListen.isBlank()) ? null : apiListen.trim();
        boolean apiServer = Boolean.parseBoolean(
                effective.getProperty(Props.API_SERVER.getName(),
                        String.valueOf(Props.API_SERVER.getDefaultValue())));
        boolean wsEnable = Boolean.parseBoolean(
                effective.getProperty(Props.API_WEBSOCKET_ENABLE.getName(),
                        String.valueOf(Props.API_WEBSOCKET_ENABLE.getDefaultValue())));
        List<PortClaim> claims = new ArrayList<>(3);
        claims.add(claim(profile, Props.API_PORT, host, apiServer, effective));
        claims.add(claim(profile, Props.P2P_PORT, host, true, effective));
        claims.add(claim(profile, Props.API_WEBSOCKET_PORT, host, wsEnable, effective));
        return claims;
    }

    private static PortClaim claim(String profile, Prop<Integer> prop, String host, boolean enabled,
            CaselessProperties effective) {
        int port;
        try {
            port = Integer.parseInt(
                    effective.getProperty(prop.getName(),
                            String.valueOf(prop.getDefaultValue())).trim());
        } catch (RuntimeException malformed) {
            // An invalid saved value is an unknown port, never a silent default.
            port = -1;
        }
        return new PortClaim(PortClaim.Module.NODE, profile, prop.getName(),
                port, host, PortClaim.Protocol.TCP, enabled, PortClaim.State.CONFIGURED);
    }

    /**
     * The MariaDB module's port declarations: every discovered profile with
     * the instance port of its saved {@code my.ini}. A profile whose
     * configuration cannot be read (no {@code my.ini}, no port key, an
     * invalid value) makes the whole source incomplete ({@code null}).
     */
    static Map<String, List<PortClaim>> mariadbProfileClaims() {
        List<String> profiles;
        try {
            profiles = DatabaseConfigurationUtils.getProfileNames(
                    null, application.module.database.gui.DatabaseConfigurationPanel.DatabaseEngine.MARIADB.toString());
        } catch (RuntimeException ex) {
            return null; // the profile list itself is a failed read
        }
        Path base = PathUtils.resolvePath(DatabaseConfigurationUtils.DATABASE_BASE_DIR)
                .resolve("MariaDB");
        Map<String, List<PortClaim>> result = new LinkedHashMap<>();
        boolean complete = true;
        for (String profile : profiles) {
            Integer port = mariadbInstancePort(base.resolve(profile));
            if (port == null) {
                complete = false; // a failed read, not "no port configured"
            } else {
                result.put(profile, List.of(new PortClaim(
                        PortClaim.Module.MARIADB, profile, "Instance",
                        port, null, PortClaim.Protocol.TCP, true, PortClaim.State.CONFIGURED)));
            }
        }
        return complete ? result : null;
    }

    /**
     * The instance port recorded in a MariaDB profile's saved {@code my.ini}
     * (the {@code port} key of the {@code [mysqld]} section), or
     * {@code null} when it cannot be determined (missing file, missing key,
     * unreadable file or an invalid value — all failures, never a default).
     */
    static Integer mariadbInstancePort(Path profileDir) {
        Path myIni = profileDir.resolve("my.ini");
        if (!Files.isRegularFile(myIni)) {
            return null;
        }
        String section = null;
        try {
            for (String line : Files.readAllLines(myIni)) {
                String trimmed = line.trim();
                if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    section = trimmed.substring(1, trimmed.length() - 1).trim().toLowerCase(Locale.ROOT);
                    continue;
                }
                if (!"mysqld".equals(section) || trimmed.isEmpty()
                        || trimmed.startsWith("#") || trimmed.startsWith(";")) {
                    continue;
                }
                int eq = trimmed.indexOf('=');
                if (eq <= 0 || !"port".equalsIgnoreCase(trimmed.substring(0, eq).trim())) {
                    continue;
                }
                try {
                    return Integer.parseInt(trimmed.substring(eq + 1).trim());
                } catch (NumberFormatException malformed) {
                    return null;
                }
            }
        } catch (IOException ex) {
            return null;
        }
        return null;
    }
}