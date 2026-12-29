# SQLite workbench write transactions

The database workbench remains read-only by default. The optional write path is an explicit, user-confirmed transaction.

- Read-only SELECT/EXPLAIN remains the default and opens the database with `OPEN_READONLY`.
- Write mode must be enabled by a separate checkbox; it is off by default.
- The write validator accepts only one INSERT, UPDATE, DELETE, REPLACE, CREATE, ALTER, or DROP statement.
- Multi-statement SQL, SQL comments, NUL characters, transaction-control statements, PRAGMA, ATTACH/DETACH, VACUUM, and other administrative commands are rejected.
- The workbench displays the database path and statement before requiring a separate Execute & commit confirmation.
- The statement runs inside one SQLite transaction. A successful statement commits; any exception rolls the transaction back.
- Database paths remain confined to the active project and limited to 64 MB. Result limits on read-only queries remain in force.

This is an advanced SQL write surface, not a schema-aware row editor. Back up important databases before applying destructive DDL or DML.
