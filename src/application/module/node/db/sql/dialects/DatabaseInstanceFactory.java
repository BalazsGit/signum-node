package application.module.node.db.sql.dialects;

import application.module.logging.context.NodeLoggers;
import application.module.node.props.PropertyService;
import application.module.node.props.Props;
import org.jooq.SQLDialect;
import org.jooq.tools.jdbc.JDBCUtils;

public class DatabaseInstanceFactory {

    public static DatabaseInstance createInstance(PropertyService propertyService, NodeLoggers loggers,
            String profileName) {
        String dbUrl = propertyService.getString(Props.DB_URL);
        SQLDialect dialect = JDBCUtils.dialect(dbUrl);

        switch (dialect) {
            case MARIADB:
            case MYSQL:
                return new DatabaseInstanceMariaDb(propertyService, loggers, profileName);
            case SQLITE:
                return new DatabaseInstanceSqlite(propertyService, loggers, profileName);
            case POSTGRES:
                return new DatabaseInstancePostgres(propertyService, loggers, profileName);
            default:
                throw new IllegalArgumentException("Database dialect not supported: " + dialect);
        }

    }
}
