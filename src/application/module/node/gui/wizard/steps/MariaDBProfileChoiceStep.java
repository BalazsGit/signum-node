package application.module.node.gui.wizard.steps;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.node.gui.wizard.WizardContext;
import application.module.node.gui.wizard.WizardStep;
import application.module.node.gui.wizard.WizardTexts;
import application.utils.gui.ConfigurationUtils;
import jiconfont.icons.font_awesome.FontAwesome;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.Box;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.Color;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The first step of the MariaDB profile-attach wizard variant (follow-up
 * plan §2): one editable combo that accepts EITHER an existing MariaDB
 * profile (attach session — the profile's saved connection data is loaded
 * into the wizard context) OR a new profile name (the original creation
 * flow).
 * <p>
 * Session identity rules (the step is the single decider, mirrored into
 * {@link WizardContext#isAttachToExistingProfile()}):
 * <ul>
 * <li>the text matches an existing profile <b>exactly</b> and that profile's
 *     metadata loads — the session attaches to it;</li>
 * <li>the text matches an existing profile exactly but its metadata cannot
 *     be loaded — an explicit error (missing, unreadable or corrupt
 *     metadata is never reinterpreted as a new profile);</li>
 * <li>the text matches an existing profile only case-insensitively — an
 *     explicit case-collision error (the profile directory would collide on
 *     a case-insensitive file system);</li>
 * <li>otherwise the text is a NEW profile name and is validated by the same
 *     SSOT rules as the creation flow ({@code isValidProfileName}, not
 *     taken).</li>
 * </ul>
 *
 * <p>Switching the choice invalidates the previous session's loaded
 * connection data (stale data from another profile never leaks into the
 * next one). All lists and loaders are injectable so headless tests drive
 * the step without the real {@code ./database} tree.
 *
 * @see MariaDBProfileNameStep
 */
public class MariaDBProfileChoiceStep implements WizardStep {

    /** The engine directory of the attachable profiles (this wizard is MariaDB-only). */
    private static final String MARIADB_ENGINE = "MariaDB";

    private final JPanel panel = new JPanel(new java.awt.BorderLayout()) {
        @Override
        public java.awt.Dimension getPreferredSize() {
            java.awt.Dimension d = super.getPreferredSize();
            return new java.awt.Dimension(0, d.height);
        }
    };
    private final JPanel content = new JPanel();
    private final JComboBox<String> choiceCombo = new JComboBox<>();
    private final javax.swing.JEditorPane statusLabel = WizardTexts.info("");
    private final Supplier<Set<String>> existingProfiles;
    private final Function<String, Boolean> loadable;
    private final String engine;

    /** Live navigation context (bound by the controller; null in standalone use). */
    private WizardContext boundContext = null;
    private final List<Consumer<WizardContext>> changeListeners = new ArrayList<>();
    private boolean programmaticChange = false;

    /**
     * Production wiring: the existing MariaDB profiles as the candidate list
     * and the database-module loader as the loadability check.
     */
    public MariaDBProfileChoiceStep() {
        this(MARIADB_ENGINE);
    }

    /** Uses the same profile-choice presentation for either server engine. */
    public MariaDBProfileChoiceStep(String engine) {
        this(engine, () -> new HashSet<>(DatabaseConfigurationUtils.getProfileNames(null, engine)),
                name -> DatabaseConfigurationUtils.loadProfile(null, engine, name) != null);
    }

    /**
     * @param existingProfiles the existing MariaDB profile names
     *                         (injectable for tests; never null)
     * @param loadable         whether an existing profile's metadata can be
     *                         loaded (injectable for tests; never null)
     */
    public MariaDBProfileChoiceStep(Supplier<Set<String>> existingProfiles,
            Function<String, Boolean> loadable) {
        this(MARIADB_ENGINE, existingProfiles, loadable);
    }

    public MariaDBProfileChoiceStep(String engine, Supplier<Set<String>> existingProfiles,
            Function<String, Boolean> loadable) {
        if (!MARIADB_ENGINE.equals(engine) && !"PostgreSQL".equals(engine)) {
            throw new IllegalArgumentException("Unsupported server engine: " + engine);
        }
        this.engine = engine;
        this.existingProfiles = existingProfiles;
        this.loadable = loadable;
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        panel.setOpaque(false);

        javax.swing.JEditorPane title = WizardTexts.heading("Select a " + engine + " profile");
        title.setAlignmentX(0f);
        title.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        content.add(title);

        javax.swing.JEditorPane blankLine = WizardTexts.info("");
        blankLine.setAlignmentX(0f);
        blankLine.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        content.add(blankLine);
        content.add(Box.createVerticalStrut(12));

        javax.swing.JTextArea info = createInfoArea(
                "Choose an existing " + engine + " profile to attach the node connection to it, "
                        + "or type a name to create a new one.");
        info.setAlignmentX(0f);
        content.add(info);
        content.add(Box.createVerticalStrut(6));

        choiceCombo.setEditable(true);
        ConfigurationUtils.styleInputComponent(choiceCombo);
        choiceCombo.setAlignmentX(0f);
        choiceCombo.setMaximumSize(new java.awt.Dimension(WizardTexts.STEP_WRAP_WIDTH,
                choiceCombo.getPreferredSize().height));
        statusLabel.setAlignmentX(0f);
        content.add(choiceCombo);
        content.add(statusLabel);

        panel.add(content, java.awt.BorderLayout.NORTH);

        choiceCombo.addActionListener(e -> {
            if (!programmaticChange) {
                onChanged();
            }
        });
    }

    /** Creates a wrapped, non-editable info area (same look as the name step). */
    private static javax.swing.JTextArea createInfoArea(String text) {
        javax.swing.JTextArea area = new javax.swing.JTextArea(text);
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setBorder(null);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        application.utils.gui.GuiFontManager.applyDefaultFont(area);
        return area;
    }

    /** Refreshes the candidate list from the (possibly changed) discovery source. */
    private void refreshCandidates() {
        programmaticChange = true;
        try {
            Object item = choiceCombo.getEditor().getItem();
            String current = item == null ? "" : item.toString();
            choiceCombo.removeAllItems();
            for (String profile : existingProfiles.get()) {
                choiceCombo.addItem(profile);
            }
            if (!current.isEmpty()) {
                choiceCombo.setSelectedItem(current);
            }
        } finally {
            programmaticChange = false;
        }
    }

    private void onChanged() {
        updateStatus();
        fireChange();
    }

    private void updateStatus() {
        String error = validate(boundContext);
        if (error != null) {
            statusLabel.setForeground(Color.RED);
            statusLabel.setText(WizardTexts.wrap(WizardTexts.escape(error)));
        } else {
            Color c = javax.swing.UIManager.getColor("Label.foreground");
            statusLabel.setForeground(c != null ? c : Color.BLACK);
            statusLabel.setText(WizardTexts.wrap(""));
        }
    }

    /** @return the current choice text (trimmed; empty when the combo is blank) */
    public String resolveChoice() {
        Object item = choiceCombo.getEditor().getItem();
        return item == null ? "" : item.toString().trim();
    }

    /** @return whether the current choice is an existing (attachable) profile */
    public boolean isExistingChoice() {
        String choice = resolveChoice();
        return !choice.isEmpty() && existingProfiles.get().contains(choice);
    }

    /**
     * Prefills the combo with the given name (trimmed). Used by the attach
     * wizard's {@code show(parent, suggestedName)} prefill path.
     *
     * @param name the profile name to prefill (non-null, non-blank)
     * @throws IllegalArgumentException if {@code name} is null or blank
     */
    public void prefill(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("The prefilled name must not be blank");
        }
        choiceCombo.getEditor().setItem(name.trim());
    }

    /** The choice combo (package access for the step's GUI regression tests). */
    JComboBox<String> getChoiceCombo() {
        return choiceCombo;
    }

    @Override
    public String getId() {
        return "PostgreSQL".equals(engine) ? "postgresql-profile-choice" : "mariadb-profile-choice";
    }

    @Override
    public String getTitle() {
        return engine + " profile";
    }

    @Override
    public FontAwesome getHeaderIcon() {
        return FontAwesome.DATABASE;
    }

    @Override
    public JComponent getPanel() {
        return panel;
    }

    @Override
    public String validate(WizardContext context) {
        String choice = resolveChoice();
        if (choice.isEmpty()) {
            return "Select an existing profile or enter a new profile name.";
        }
        Set<String> existing = existingProfiles.get();
        if (existing.contains(choice)) {
            // Attach mode: the profile must actually be loadable — a
            // missing/corrupt metadata file is an explicit error, never a
            // silent new profile.
            if (!Boolean.TRUE.equals(loadable.apply(choice))) {
                return "The profile '" + choice + "' exists but its metadata could not be "
                        + "read. Fix it in the Database module and retry — it is not "
                        + "treated as a new profile.";
            }
            return null;
        }
        for (String existingName : existing) {
            if (existingName.equalsIgnoreCase(choice) && !existingName.equals(choice)) {
                return "A profile named '" + existingName + "' already exists. Select it "
                        + "to attach, or use a different name.";
            }
        }
        if (!DatabaseConfigurationUtils.isValidProfileName(choice)) {
            return "Invalid profile name '" + choice + "' (use letters, digits, '-' or '_', "
                    + "starting with a letter or '_').";
        }
        return null;
    }

    @Override
    public void onExit(WizardContext context) {
        String choice = resolveChoice();
        boolean attach = !choice.isEmpty() && existingProfiles.get().contains(choice);
        context.setCustomName(attach ? null : choice);
        context.setName(choice);
        context.setAttachToExistingProfile(attach);
        if (attach) {
            loadConnectionData(context, choice);
        } else {
            clearConnectionData(context);
        }
    }

    @Override
    public void onEnter(WizardContext context) {
        refreshCandidates();
        updateStatus();
    }

    @Override
    public void bindContext(WizardContext context) {
        this.boundContext = context;
        refreshCandidates();
        updateStatus();
    }

    @Override
    public void addChangeListener(Consumer<WizardContext> listener) {
        if (listener != null) {
            changeListeners.add(listener);
        }
    }

    private void fireChange() {
        if (boundContext == null) {
            return;
        }
        // A choice change invalidates the previous session's loaded data so
        // one profile's connection can never leak into the other's session.
        clearConnectionData(boundContext);
        String choice = resolveChoice();
        boolean attach = !choice.isEmpty() && existingProfiles.get().contains(choice);
        boundContext.setCustomName(attach ? null : choice);
        boundContext.setName(choice);
        boundContext.setAttachToExistingProfile(attach);
        for (Consumer<WizardContext> listener : changeListeners) {
            listener.accept(boundContext);
        }
    }

    /**
     * Loads the attached profile's saved connection data into the context
     * (read-only: the first database entry and its first user), then prefills
     * the session's database/user drafts (follow-up plan §2.1 — the
     * Databases, Users and Summary steps render from those drafts, so an
     * attach session must start with the profile's saved records instead of
     * empty). A load failure clears the data instead of leaving a partial
     * record.
     */
    private void loadConnectionData(WizardContext context, String profileName) {
        clearConnectionData(context);
        try {
            DatabaseConfigurationUtils.DbProfile profile =
                    DatabaseConfigurationUtils.loadProfile(null, engine, profileName);
            if (profile == null || profile.databases.isEmpty()) {
                return;
            }
            DatabaseConfigurationUtils.DbInstance instance = profile.databases.get(0);
            context.setDbJdbcUrl(instance.url);
            context.setDbName(instance.name);
            context.setPrimaryDatabase(instance.name);
            if (!instance.users.isEmpty()) {
                DatabaseConfigurationUtils.DbUser user = instance.users.get(0);
                context.setDbUser(user.username);
                context.setDbPassword(user.password == null ? "" : user.password);
                context.setPrimaryUser(user.username);
                context.setPrimaryUserHost(user.host);
            }
            loadDrafts(context, profile);
        } catch (RuntimeException loadError) {
            clearConnectionData(context);
        }
    }

    /**
     * Prefills the session's database and user drafts from the profile's
     * saved records. The loader flattens both the portable installer format
     * and the generic {@code databases} format, so one pass covers both. A
     * user's grants are aggregated per account (username@host) across the
     * databases it is scoped to; a missing permission string prefills as
     * {@code ALL} (the account is that database's own connection account).
     *
     * @param context the wizard context to fill
     * @param profile the loaded profile (must not be null)
     */
    private void loadDrafts(WizardContext context, DatabaseConfigurationUtils.DbProfile profile) {
        // Databases (deduplicated by name, first-seen order preserved).
        List<WizardContext.DatabaseDraft> dbDrafts = new ArrayList<>();
        Set<String> seenDb = new LinkedHashSet<>();
        for (DatabaseConfigurationUtils.DbInstance instance : profile.databases) {
            if (instance != null && instance.name != null && !instance.name.isBlank()
                    && seenDb.add(instance.name.trim())) {
                dbDrafts.add(new WizardContext.DatabaseDraft(instance.name.trim(), null));
            }
        }
        context.setDatabasesDraft(dbDrafts);

        // Users: a portable-format account with grants on several databases
        // appears once per database in the flattened profile, so its grants
        // are merged per account.
        Map<String, String> passwordByAccount = new LinkedHashMap<>();
        Map<String, Map<String, String>> grantsByAccount = new LinkedHashMap<>();
        for (DatabaseConfigurationUtils.DbInstance instance : profile.databases) {
            if (instance == null || instance.name == null) {
                continue;
            }
            for (DatabaseConfigurationUtils.DbUser user : instance.users) {
                if (user == null || user.username == null || user.username.isBlank()) {
                    continue;
                }
                String account = accountKey(user);
                if (user.password != null) {
                    passwordByAccount.put(account, user.password);
                }
                String permissions = user.permissions == null || user.permissions.isBlank()
                        ? "ALL"
                        : user.permissions;
                grantsByAccount.computeIfAbsent(account, a -> new LinkedHashMap<>())
                        .putIfAbsent(instance.name, permissions);
            }
        }
        List<WizardContext.UserDraft> userDrafts = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> entry : grantsByAccount.entrySet()) {
            String account = entry.getKey();
            int at = account.lastIndexOf('@');
            List<WizardContext.GrantDraft> grants = new ArrayList<>();
            for (Map.Entry<String, String> grant : entry.getValue().entrySet()) {
                grants.add(new WizardContext.GrantDraft(grant.getKey(), grant.getValue()));
            }
            userDrafts.add(new WizardContext.UserDraft(
                    account.substring(0, at),
                    account.substring(at + 1),
                    passwordByAccount.getOrDefault(account, ""),
                    grants));
        }
        context.setUsersDraft(userDrafts);
    }

    /** The unique account key (username@host, host defaulting to {@code localhost}). */
    private static String accountKey(DatabaseConfigurationUtils.DbUser user) {
        String host = user.host == null || user.host.isBlank() ? "localhost" : user.host;
        return user.username + "@" + host;
    }

    /** Clears the session's connection data and drafts (stale-profile guard). */
    private void clearConnectionData(WizardContext context) {
        context.setDbJdbcUrl(null);
        context.setDbUser("");
        context.setDbPassword("");
        if ("PostgreSQL".equals(engine)) {
            context.setDbName("");
            context.setDbPort(-1);
            context.setAdminUsername(null);
            context.setAdminPassword(null);
        }
        context.setPrimaryDatabase(null);
        context.setPrimaryUser(null);
        context.setPrimaryUserHost(null);
        context.setDatabasesDraft(null);
        context.setUsersDraft(null);
    }
}