package application.module.node;

import application.module.database.DatabaseStartup;
import application.module.node.profile.NodeProfile;
import application.module.node.profile.NodeProfileRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

/**
 * Commit B - the db-before-node boot gate in {@link NodeModule#start()}.
 * <p>
 * Drives the multi-node boot path with a statically-mocked profile repository (a single
 * NON-autostart profile, so no real node is started) and a statically-mocked
 * {@link DatabaseStartup} facade, and asserts the gate triggers the database auto-start and
 * performs the bounded readiness wait in the multi-node path. A negative case asserts the
 * gate is skipped when no profiles exist (the empty-profiles early return precedes it).
 * </p>
 */
@DisplayName("Commit B - NodeModule db-before-node boot gate")
class NodeModuleDatabaseGateTest {

    @Test
    @DisplayName("start() triggers the DB auto-start gate before the node fan-out")
    void startTriggersDatabaseGate() {
        NodeProfile profile = mock(NodeProfile.class);
        when(profile.getName()).thenReturn("dbgate");
        when(profile.isAutostart()).thenReturn(false);

        try (MockedStatic<NodeProfileRepository> repo = mockStatic(NodeProfileRepository.class);
             MockedStatic<DatabaseStartup> db = mockStatic(DatabaseStartup.class)) {
            repo.when(NodeProfileRepository::loadAll).thenReturn(new NodeProfile[]{profile});
            repo.when(() -> NodeProfileRepository.inStartupOrder(any()))
                    .thenAnswer(invocation -> invocation.getArgument(0));
            db.when(() -> DatabaseStartup.awaitAutoStartedDatabasesReady(anyLong()))
                    .thenReturn(true);

            new NodeModule().start();

            db.verify(DatabaseStartup::startAutoStartedDatabases);
            db.verify(() -> DatabaseStartup.awaitAutoStartedDatabasesReady(120_000L));
        }
    }

    @Test
    @DisplayName("no profiles -> the gate is skipped (empty-profiles early return precedes it)")
    void noProfilesSkipsGate() {
        try (MockedStatic<NodeProfileRepository> repo = mockStatic(NodeProfileRepository.class);
             MockedStatic<DatabaseStartup> db = mockStatic(DatabaseStartup.class)) {
            repo.when(NodeProfileRepository::loadAll).thenReturn(new NodeProfile[0]);
            repo.when(() -> NodeProfileRepository.inStartupOrder(any()))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            new NodeModule().start();

            db.verify(DatabaseStartup::startAutoStartedDatabases, never());
        }
    }
}
