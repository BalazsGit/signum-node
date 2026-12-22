package application.module.node.db.sql.dialects;

import application.module.logging.context.NodeLoggers;
import application.module.node.db.sql.ProfileAwareThreadFactory;
import application.module.node.props.PropertyService;
import application.module.node.props.Props;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.logging.log4j.Logger;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

public abstract class DatabaseInstanceBaseImpl implements DatabaseInstance {

    /**
     * Per-class (base FQCN) log4j logger from the node's isolated context
     * (P3-B1). Subclasses shadow this field with their own FQCN logger,
     * preserving the per-class logger names of the former static loggers.
     */
    protected final Logger logger;

    private final HikariDataSource dataSource;
    private HikariConfig config = new HikariConfig();
    protected PropertyService propertyService;

    protected DatabaseInstanceBaseImpl(PropertyService propertyService, NodeLoggers loggers, String profileName) {
        this.propertyService = propertyService;
        this.logger = loggers.forClass(DatabaseInstanceBaseImpl.class);
        String dbUrl = propertyService.getString(Props.DB_URL);
        String dbUsername = propertyService.getString(Props.DB_USERNAME);
        String dbPassword = propertyService.getString(Props.DB_PASSWORD);
        logger.debug("Database jdbc url set to: {}", dbUrl);
        config.setJdbcUrl(dbUrl);
        config.setAutoCommit(true);
        if (dbUsername != null) {
            config.setUsername(dbUsername);
        }
        if (dbPassword != null) {
            config.setPassword(dbPassword);
        }
        config.setMaximumPoolSize(propertyService.getInt(Props.DB_CONNECTIONS));
        config = this.configureImpl(config);
        // Tag this profile's HikariCP pool worker threads with the owning profile so the
        // JVM-global 3rd-party DB lines they emit (HikariCP / jOOQ / JDBC driver) can be
        // routed to this profile's console (see ProfileAwareThreadFactory, ProfileLogMdc).
        // A null/blank profile name (unit tests, pre-node paths) keeps HikariCP's default
        // factory in place - zero behavior change.
        if (profileName != null && !profileName.isEmpty()) {
            config.setThreadFactory(new ProfileAwareThreadFactory(profileName));
        }
        dataSource = new HikariDataSource(config);
    }

    protected abstract HikariConfig configureImpl(HikariConfig config);

    protected abstract void onShutdownImpl();

    protected abstract void onStartupImpl();

    protected void executeSQL(String sql) {
        try {
            Connection c = dataSource.getConnection();
            Statement stmt = c.createStatement();
            stmt.execute(sql);
        } catch (SQLException e) {
            logger.error(e.toString(), e);
        }
    }

    @Override
    public void onShutdown() {
        if (dataSource == null || dataSource.isClosed()) {
            return;
        }
        Throwable firstException = null;
        try {
            this.onShutdownImpl();
        } catch (Throwable t) {
            logger.error("Error during database specific shutdown", t);
            firstException = t;
        }

        if (!dataSource.isClosed()) {
            logger.info("Closing Database connections...");
            try {
                dataSource.close();
            } catch (Throwable t) {
                logger.error("Error closing data source", t);
                if (firstException == null) {
                    firstException = t;
                }
            }
        }
        if (firstException != null) {
            if (firstException instanceof RuntimeException) {
                throw (RuntimeException) firstException;
            }
            throw new RuntimeException("Error during DatabaseInstance shutdown", firstException);
        }
    }

    @Override
    public void onStartup() {
        if (dataSource != null) {
            this.onStartupImpl();
        }
    }

    @Override
    public HikariConfig getConfig() {
        return this.config;
    }

    @Override
    public HikariDataSource getDataSource() {
        return this.dataSource;
    }

    @Override
    public String getMigrationSqlScriptPath() {
        return "classpath:/" + DEFAULT_SQL_MIGRATION_PATH + getDialect().name().toLowerCase();
    }

    @Override
    public String getMigrationClassPath() {
        return "classpath:/" + DEFAULT_MIGRATION_PACKAGE.replace('.', '/');
    }
}
