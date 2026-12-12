package application.module.node.gui.wizard.steps;

import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.GuiFontManager;
import jiconfont.icons.font_awesome.FontAwesome;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Dimension;

/**
 * MariaDB profile wizard step 5 (final) — read-only summary before saving
 * the connection (the node wizard's {@link SummaryStep} pattern).
 * <p>
 * Re-renders on every {@code onEnter} (the controller calls it when the step
 * becomes visible), so the summary always reflects the final context: the
 * profile name, the target convention directory, the composed JDBC URL and
 * the database user, plus a warning when the installation step was skipped.
 * </p>
 */
public class MariaDBSummaryStep implements WizardStep {

    private final JPanel panel = new JPanel(new BorderLayout(0, 28)) {
        @Override
        public Dimension getPreferredSize() {
            return new Dimension(super.getMinimumSize().width, super.getPreferredSize().height);
        }
    };
    private final JTextArea text = new JTextArea(10, 46);

    public MariaDBSummaryStep() {
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        javax.swing.JEditorPane title = WizardTexts.responsiveHeading("Summary — review before creating the profile");
        title.setMinimumSize(new Dimension(0, 0));
        panel.add(title, BorderLayout.NORTH);

        text.setEditable(false);
        text.setLineWrap(false);
        GuiFontManager.applyDefaultFont(text);
        JScrollPane scroll = new JScrollPane(text);
        scroll.setPreferredSize(new java.awt.Dimension(460, 160));
        scroll.setMinimumSize(new Dimension(0, 0));
        panel.add(scroll, BorderLayout.CENTER);
    }

    /** Re-renders the summary from the context (called by the controller on entry). */
    @Override
    public void onEnter(WizardContext context) {
        StringBuilder sb = new StringBuilder();
        sb.append("Profile name : ").append(nvl(context.getName())).append('\n');
        sb.append("Engine       : MariaDB (fixed)").append('\n');
        sb.append("Connection   : ").append(describeConnection(context)).append('\n');
        sb.append("Directory    : ./database/MariaDB/").append(context.getName() == null ? "<name>" : context.getName())
                .append("/profile.json");
        text.setText(sb.toString());
    }

    private String describeConnection(WizardContext context) {
        String url = context.getDbJdbcUrl();
        if (url == null || url.isBlank()) {
            return "(not collected yet)";
        }
        String desc = url + "  user='" + nvl(context.getDbUser()) + "'";
        if (context.isDbInstallSkipped()) {
            desc += "  [warning: the installation step was skipped — make sure the MariaDB server is installed and running]";
        }
        return desc;
    }

    private String nvl(String s) {
        return s == null || s.isEmpty() ? "(unset)" : s;
    }

    @Override
    public String getId() {
        return "mariadb-summary";
    }

    @Override
    public String getTitle() {
        return "Summary";
    }

    @Override
    public FontAwesome getHeaderIcon() {
        return FontAwesome.CHECK;
    }

    @Override
    public JComponent getPanel() {
        return panel;
    }

    @Override
    public String validate(WizardContext context) {
        if (context.getName() == null || context.getName().isBlank()) {
            return "Profile name is missing.";
        }
        if (context.getDbJdbcUrl() == null || context.getDbJdbcUrl().isBlank()) {
            return "The database connection is missing — go back to the connection step.";
        }
        return null;
    }
}
