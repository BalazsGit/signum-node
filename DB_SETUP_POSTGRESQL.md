# Install PostgreSQL
> The minimum required version is __16.9!__

## In-app download

On Windows x64, **Databases → New profile → PostgreSQL** lists EDB's published
PostgreSQL binary archives. The installer checks the vendor's SHA-256 checksum
before extraction and refuses to replace an existing installation directory.
The third version selector is EDB's installer revision (for example, `17.12.4`
selects PostgreSQL `17.12`, installer revision `4`).

The former default GitHub endpoint and the older `example.com` placeholder in
`database/settings.json` are recognized as defaults and use the EDB source
instead, without modifying the settings file. Explicitly configured alternative
endpoints retain their previous behavior; their downloads do not use the EDB
checksum mechanism. Other platforms require a separately configured compatible
source or a manual installation.

The node setup wizard also offers the profile-bound download view. Downloading
there does not initialize PostgreSQL; initialize the profile in the Database
module before connecting to it. In the profile's **Instance** section, enter the
port and initial administrator credentials, then select **Initialize Database**.

For an optional live installer smoke test on Windows, run
`$env:SIGNUM_POSTGRES_VENDOR_SMOKE='true'; .\gradlew.bat test --rerun-tasks --tests application.module.database.profile.PostgresVendorLiveTest`.
It downloads and extracts a large vendor archive into a temporary directory,
verifies it, and does not start a database server.

The profile wizard has a separate initialization step. It refuses to overwrite an
existing data directory. Saving `postgresql.conf` updates edited settings only;
if the file changed externally, reload the profile before saving. Use the
wizard's **Start Database** action before provisioning databases and users.
The node's linked JDBC editor lists both saved generic connections and the
profile's locally created databases and granted users. For the same local
connection and role, the portable profile's current credentials take precedence.
PostgreSQL's `global` grant entry applies to the `postgres` maintenance database,
not automatically to every database.

### Linking an existing profile

The **+** button next to a PostgreSQL JDBC URL opens the PostgreSQL profile
wizard. Choose an existing profile to select one of its saved connection URLs
and users, or choose a new name to create a profile. Attaching an existing
profile does not install, initialize, start, or rewrite the profile just by
selecting it. The selected URL and user are rechecked when finishing.
If a linked profile becomes unavailable, the JDBC editor retains the recorded
assignment and connection details in Custom mode instead of switching to
another profile. Select Custom explicitly to remove the recorded assignment.

To create databases or users, start the profile's PostgreSQL server explicitly.
Before modifying it, the wizard verifies that its `data_directory` matches the
selected profile. For a new user, choose direct PostgreSQL database privileges
separately for each profile-managed local database. These are database-level
privileges, not table-level read/write grants.

For an existing profile-managed user, select **Load direct permissions** to read
the current server ACL before editing. A mismatch with saved profile metadata is
indicated; the displayed values come from the server. Only direct `CONNECT`,
`CREATE` and `TEMPORARY` privileges on profile-managed databases can be changed.
Database ownership, another grantor, or a grant option makes that database's
permissions read-only; connection-only users are also read-only. Other grants
and unrelated metadata are preserved. Removing a direct privilege does not
necessarily remove access granted through `PUBLIC`, role membership, another
grantor, or ownership. The key button separately changes a managed user's
password; saving permissions alone does not change it.

Editing existing direct permissions requires a PostgreSQL superuser. Saving takes
short, non-waiting locks on the shared role and database catalogs, checks the
live role, database and grant identities, and applies the changes in one
transaction. Other role or database administration can briefly be blocked.
Lock contention, server-side changes since loading, or dependent grants reject
the save rather than silently cascading a revoke. Reload permissions or reopen
the wizard after a conflict.

The database transaction and profile file save cannot be atomic together. If
the database commit succeeds or its outcome is uncertain but metadata saving
fails, the row reports a partial result and cannot be retried in that wizard.
Check both the server and profile before reopening and retrying.

The optional `PostgresDirectGrantsIntegrationTest` creates and drops uniquely
named roles and databases. Run it only on a disposable localhost cluster. Set
`SIGNUM_POSTGRES_ACL_TEST=true`, `SIGNUM_POSTGRES_ACL_DATA` to its data directory,
and `SIGNUM_POSTGRES_ACL_PORT`, `SIGNUM_POSTGRES_ACL_ADMIN` and
`SIGNUM_POSTGRES_ACL_PASSWORD` to its connection details. The data directory
must contain a `.signum-acl-isolated-test` marker; the test also verifies the
connected server's data directory before making changes.

### Profile assignments

The Database module's **PostgreSQL** tab has **Profiles** and **Assignments**
views, like MariaDB. Assignments is a read-only view of saved node connections
and local PostgreSQL profile metadata, not a live server inspection. It reloads
when selected and has a refresh button and search field. If a refresh fails, the
previous results may be stale.

- **confirmed**: the explicit profile link and the saved endpoint and database
  uniquely agree.
- **inferred**: there is no explicit link, but endpoint and database uniquely
  identify a profile.
- **mismatch**: an explicit link exists but the saved connection does not
  confirm it.
- **unresolved**: the link is invalid or for another engine, the profile is
  missing, or the connection cannot be resolved uniquely; **unassigned** marks a
  database profile without an assigned node.

Matching is conservative: hostnames and IP addresses are not assumed equivalent,
and wildcard or multiple `listen_addresses` are not expanded. Multi-host JDBC
URLs and URLs with embedded user information are not resolved. A connection can
therefore be usable even when the view cannot confirm its assignment.

## Manual download

Prefer your own install? Download [PostgreSQL](https://www.postgresql.org/download/) and continue with the
manual setup below.

## Linux (Ubuntu/Debian)

```bash
sudo sh -c 'echo "deb https://apt.postgresql.org/pub/repos/apt $(lsb_release -cs)-pgdg main" > /etc/apt/sources.list.d/pgdg.list'
wget --quiet -O - https://www.postgresql.org/media/keys/ACCC4CF8.asc | sudo apt-key add -
sudo apt-get update
sudo apt-get -y install postgresql 
```

# Initial Set up
Once installed you need to run a least minimum initialization of your database server:

- Create a database
- Create a user (representing the Signum Node)
- Give user access to the database

Run `psql` in your command line; You should see something like this:

```
user@computer:~$ psql
psql (16.1 (Ubuntu 16.1-1.pgdg20.04+1), server 12.17 (Ubuntu 12.17-1.pgdg20.04+1))
Type "help" for help.

user=#
```
> This is on Linux, but it might be somehow similar on Windows, or Mac.

Then execute the following commands in the `psql` prompt.

## For Main Net

The main net should be the preferred setup, unless you want to do some development.

```sql
-- Create the user (choose another password if you want)
CREATE USER signumnode WITH PASSWORD 's1gn00m_n0d3';

-- Create the database
CREATE DATABASE signum OWNER=signumnode;
```

Now, you need to configure your database connection in the `./conf/node.properties` file

In node.properties file:
```properties
DB.Url=jdbc:postgresql://localhost:5432/signum
DB.Username=signumnode
# The chosen password
DB.Password=s1gn00m_n0d3
```

## For Test Net

> Testnet is usually only for slightly advanced users. The testnet allows you "play" around without having to buy/get real SIGNA. 
> Ask the community to get some "play money" (TSIGNA).   

If you switch often between Main and Testnet networks it might be interesting to set up Postgres for both networks.
Just create another database and grant the Signum Node access to that database. 
We assume that the user `signumnode` exists already.

```sql
-- Create the database
CREATE DATABASE signum_testnet OWNER=signumnode;
```

Then you can switch between both networks by just changing the properties accordingly:

In node.properties file:
```properties
node.network = signum.net.TestnetNetwork
DB.Url=jdbc:postgresql://localhost:5432/signum_testnet
DB.Username=signumnode
DB.Password=s1gn00m_n0d3
```

# Performance Optimisation 
If you have a server or PC with > 8GB RAM, you should set the following values in the postgresql.conf file of the Postgres Server:

```properties
shared_buffers = 4GB                
work_mem = 64MB                    
maintenance_work_mem = 512MB      
wal_writer_delay = 200ms           
wal_buffers = 16MB                 
checkpoint_timeout = 15min        
checkpoint_completion_target = 0.9 
synchronous_commit = off          
effective_cache_size = 8GB  
```

`effective_cache_size` should be max 75% of the  RAM

You need to restart the service after setting the values.