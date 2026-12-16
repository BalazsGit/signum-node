package application.module.database;
import application.utils.config.ModuleIds;

import application.api.Module;
import application.api.ModuleContext;
import application.module.database.gui.DatabaseConfigurationPanel;
import application.module.database.gui.MariaDBLogMonitor;

import javax.swing.JComponent;

public class DatabaseModule implements Module {

    private MariaDBLogMonitor logMonitor;

    @Override
    public String getId() {
        return ModuleIds.DATABASE;
    }

    @Override
    public String getDisplayName() {
        return "Database"; // This can be customized as per your preference.
    }

    @Override
    public void init(ModuleContext context) {
        // Initialize database configurations here
        // Create directory structure and load profiles from files as per the specified
        // guidelines.
        // Example: createDirectoryStructure();
        // loadProfilesFromFileSystem();
    }

    @Override
    public void start() {
        if (logMonitor == null) {
            logMonitor = new MariaDBLogMonitor();
            logMonitor.start();
        }
    }

    @Override
    public void stop() {
        if (logMonitor != null) {
            logMonitor.close();
            logMonitor = null;
        }
    }

    @Override
    public JComponent getUI() {
        // Provide the UI component for configuring and managing databases
        return new DatabaseConfigurationPanel(); // Adjust this according to your requirement
    }
}