package org.leng.storage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseManagerSqlTest {

    @Test
    void parse_acceptsEverySupportedAlias() {
        assertEquals(SqlDialect.SQLITE, SqlDialect.parse("sqlite"));
        assertEquals(SqlDialect.MYSQL, SqlDialect.parse("MySQL"));
        assertEquals(SqlDialect.MARIADB, SqlDialect.parse(" mariadb "));
        assertEquals(SqlDialect.POSTGRESQL, SqlDialect.parse("postgresql"));
        assertEquals(SqlDialect.POSTGRESQL, SqlDialect.parse("postgres"));
        assertEquals(SqlDialect.POSTGRESQL, SqlDialect.parse("pgsql"));
        assertNull(SqlDialect.parse("oracle"));
        assertNull(SqlDialect.parse(null));
    }

    @Test
    void onlySqliteIsLocal() {
        assertFalse(SqlDialect.SQLITE.isNetwork());
        assertTrue(SqlDialect.MYSQL.isNetwork());
        assertTrue(SqlDialect.MARIADB.isNetwork());
        assertTrue(SqlDialect.POSTGRESQL.isNetwork());

        assertTrue(SqlDialect.MYSQL.isMySqlFamily());
        assertTrue(SqlDialect.MARIADB.isMySqlFamily());
        assertFalse(SqlDialect.POSTGRESQL.isMySqlFamily());
        assertFalse(SqlDialect.SQLITE.isMySqlFamily());
    }

    @Test
    void indexColumn_prefixesOnlyForMySqlFamily() {
        assertEquals("target(" + SqlDialect.INDEX_PREFIX_CHARS + ")", SqlDialect.MYSQL.indexColumn("target"));
        assertEquals("actor(" + SqlDialect.INDEX_PREFIX_CHARS + ")", SqlDialect.MARIADB.indexColumn("actor"));
        assertEquals("target", SqlDialect.SQLITE.indexColumn("target"));
        assertEquals("target", SqlDialect.POSTGRESQL.indexColumn("target"));
    }

    @Test
    void upsertTail_usesNativeQuoteStylePerDialect() {
        assertEquals("ON DUPLICATE KEY UPDATE staff = VALUES(staff), reason = VALUES(reason)",
                SqlDialect.MYSQL.upsertTail("target", new String[]{"staff", "reason"}));
        assertEquals("ON DUPLICATE KEY UPDATE staff = VALUES(staff), reason = VALUES(reason)",
                SqlDialect.MARIADB.upsertTail("target", new String[]{"staff", "reason"}));
        assertEquals("ON CONFLICT(target) DO UPDATE SET staff = excluded.staff, reason = excluded.reason",
                SqlDialect.POSTGRESQL.upsertTail("target", new String[]{"staff", "reason"}));
        assertEquals("ON CONFLICT(target) DO UPDATE SET staff = excluded.staff",
                SqlDialect.SQLITE.upsertTail("target", new String[]{"staff"}));
    }

    @Test
    void upsertTail_supportsCompositeConflictTarget() {
        assertEquals("ON CONFLICT(player_name, ip) DO UPDATE SET last_seen = excluded.last_seen",
                SqlDialect.POSTGRESQL.upsertTail("player_name, ip", new String[]{"last_seen"}));
    }

    @Test
    void insertIgnore_syntaxDiffersPerDialect() {
        assertEquals("INSERT IGNORE INTO ", SqlDialect.MYSQL.insertIgnorePrefix());
        assertEquals("", SqlDialect.MYSQL.insertIgnoreTail("meta_key"));

        assertEquals("INSERT OR IGNORE INTO ", SqlDialect.SQLITE.insertIgnorePrefix());
        assertEquals("", SqlDialect.SQLITE.insertIgnoreTail("meta_key"));

        assertEquals("INSERT INTO ", SqlDialect.POSTGRESQL.insertIgnorePrefix());
        assertEquals(" ON CONFLICT(meta_key) DO NOTHING", SqlDialect.POSTGRESQL.insertIgnoreTail("meta_key"));
    }

    @Test
    void columnDefinition_matchesDialectTypeSystem() {
        assertEquals("INTEGER PRIMARY KEY AUTOINCREMENT", SqlDialect.SQLITE.integerPrimaryKey());
        assertEquals("INT AUTO_INCREMENT PRIMARY KEY", SqlDialect.MYSQL.integerPrimaryKey());
        assertEquals("INT AUTO_INCREMENT PRIMARY KEY", SqlDialect.MARIADB.integerPrimaryKey());
        assertEquals("SERIAL PRIMARY KEY", SqlDialect.POSTGRESQL.integerPrimaryKey());

        assertEquals("INTEGER", SqlDialect.SQLITE.booleanType());
        assertEquals("BOOLEAN", SqlDialect.MYSQL.booleanType());
        assertEquals("BOOLEAN", SqlDialect.MARIADB.booleanType());
        assertEquals("SMALLINT", SqlDialect.POSTGRESQL.booleanType());

        assertEquals("INTEGER", SqlDialect.SQLITE.longType());
        assertEquals("BIGINT", SqlDialect.MARIADB.longType());
        assertEquals("BIGINT", SqlDialect.POSTGRESQL.longType());

        assertEquals("TEXT", SqlDialect.SQLITE.varchar(191));
        assertEquals("VARCHAR(191)", SqlDialect.POSTGRESQL.varchar(191));
        assertEquals("TEXT PRIMARY KEY", SqlDialect.SQLITE.textPrimaryKey());
        assertEquals("VARCHAR(191) PRIMARY KEY", SqlDialect.POSTGRESQL.textPrimaryKey());
    }

    @Test
    void postgresBooleanColumns_useNumericStorage() {
        assertEquals("SMALLINT", SqlDialect.POSTGRESQL.booleanType(),
                "PostgreSQL 原生 BOOLEAN 不接受 DEFAULT 0 与 active = 1 这类写法，布尔列必须以 0/1 存放");
        assertEquals("INTEGER", SqlDialect.SQLITE.booleanType());
        assertEquals("BOOLEAN", SqlDialect.MYSQL.booleanType());
        assertEquals("BOOLEAN", SqlDialect.MARIADB.booleanType());
    }

    @Test
    void renameTable_syntaxDiffersPerDialect() {
        assertEquals("RENAME TABLE bans_v3 TO bans", SqlDialect.MYSQL.renameTable("bans_v3", "bans"));
        assertEquals("RENAME TABLE bans_v3 TO bans", SqlDialect.MARIADB.renameTable("bans_v3", "bans"));
        assertEquals("ALTER TABLE bans_v3 RENAME TO bans", SqlDialect.SQLITE.renameTable("bans_v3", "bans"));
        assertEquals("ALTER TABLE bans_v3 RENAME TO bans", SqlDialect.POSTGRESQL.renameTable("bans_v3", "bans"));
    }

    @Test
    void lockingRead_onlyOnDatabasesThatSupportIt() {
        assertEquals(" FOR UPDATE", SqlDialect.MYSQL.lockingReadSuffix());
        assertEquals(" FOR UPDATE", SqlDialect.MARIADB.lockingReadSuffix());
        assertEquals(" FOR UPDATE", SqlDialect.POSTGRESQL.lockingReadSuffix());
        assertEquals("", SqlDialect.SQLITE.lockingReadSuffix());
        assertFalse(SqlDialect.SQLITE.locksRows());
    }

    @Test
    void catalogQueries_neverUseMySqlOnlyFunctionsOnPostgres() {
        assertTrue(SqlDialect.MYSQL.columnExistsSql().contains("DATABASE()"));
        assertTrue(SqlDialect.MARIADB.columnExistsSql().contains("DATABASE()"));
        assertFalse(SqlDialect.POSTGRESQL.columnExistsSql().contains("DATABASE()"));
        assertTrue(SqlDialect.POSTGRESQL.columnExistsSql().contains("current_schema()"));

        assertTrue(SqlDialect.MYSQL.indexExistsSql().contains("STATISTICS"));
        assertFalse(SqlDialect.POSTGRESQL.indexExistsSql().contains("STATISTICS"));
        assertTrue(SqlDialect.POSTGRESQL.indexExistsSql().contains("pg_indexes"));
    }

    @Test
    void readBoolean_normalizesEveryStorageForm() {
        assertTrue(SqlDialect.SQLITE.readBoolean(1));
        assertFalse(SqlDialect.SQLITE.readBoolean(0));
        assertTrue(SqlDialect.POSTGRESQL.readBoolean((short) 1));
        assertTrue(SqlDialect.MYSQL.readBoolean(Boolean.TRUE));
        assertTrue(SqlDialect.MYSQL.readBoolean("true"));
        assertTrue(SqlDialect.MYSQL.readBoolean("t"));
        assertTrue(SqlDialect.MYSQL.readBoolean("1"));
        assertFalse(SqlDialect.MYSQL.readBoolean("0"));
        assertFalse(SqlDialect.MYSQL.readBoolean(null));
        assertFalse(SqlDialect.MYSQL.readBoolean(0L));
    }

    @Test
    void poolName_identifiesBackendInLogs() {
        assertEquals("Lengbanlist-MySQL", SqlDialect.MYSQL.poolName());
        assertEquals("Lengbanlist-MariaDB", SqlDialect.MARIADB.poolName());
        assertEquals("Lengbanlist-PostgreSQL", SqlDialect.POSTGRESQL.poolName());
    }
}
