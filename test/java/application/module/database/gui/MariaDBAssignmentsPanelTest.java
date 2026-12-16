package application.module.database.gui;

import application.module.database.profile.MariaDbAssignmentResolver.NodeLink;
import application.module.database.profile.MariaDbAssignmentResolver.ProfileRef;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MariaDBAssignmentsPanelTest {
    @Test
    void showsEveryConsumerAndUnresolvedLinks() {
        List<ProfileRef> profiles = List.of(
                new ProfileRef("prod", "localhost", 3306, List.of("first", "second")));
        List<NodeLink> links = List.of(
                new NodeLink("a", "jdbc:mariadb://localhost/first", "MariaDB:prod"),
                new NodeLink("b", "jdbc:mariadb://localhost/second", "MariaDB:prod"),
                new NodeLink("c", "jdbc:mariadb://remote/missing", null));

        var rows = MariaDBAssignmentsPanel.rowsFor(links, profiles);

        assertEquals(3, rows.size());
        assertEquals("Node/a", rows.get(0).moduleProfile());
        assertEquals("Node/b", rows.get(1).moduleProfile());
        assertEquals("(unresolved)", rows.get(2).profile());
        assertEquals("Node/c", rows.get(2).moduleProfile());
        assertEquals("unresolved", rows.get(2).status());
    }
}
