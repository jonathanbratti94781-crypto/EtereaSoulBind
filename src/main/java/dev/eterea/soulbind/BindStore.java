package dev.eterea.soulbind;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/** SQLite: vínculos, snapshots e cooldowns. Uso só na thread principal. */
public final class BindStore {

    private final Logger log;
    private Connection db;

    public BindStore(Logger log) { this.log = log; }

    public boolean open(File dataFolder) {
        try {
            Class.forName("org.sqlite.JDBC");
            if (!dataFolder.exists()) dataFolder.mkdirs();
            db = DriverManager.getConnection("jdbc:sqlite:" + new File(dataFolder, "soulbind.db"));
            try (Statement st = db.createStatement()) {
                st.executeUpdate("PRAGMA journal_mode=WAL");
                st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS binds (
                      id TEXT PRIMARY KEY,
                      owner TEXT NOT NULL,
                      owner_name TEXT,
                      state TEXT NOT NULL,
                      generation INTEGER NOT NULL DEFAULT 1,
                      slot INTEGER NOT NULL DEFAULT -1,
                      snapshot BLOB,
                      created_at INTEGER NOT NULL,
                      updated_at INTEGER NOT NULL
                    )""");
                st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_binds_owner ON binds(owner)");
                st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS cooldowns (
                      uuid TEXT PRIMARY KEY,
                      last_unbind INTEGER NOT NULL DEFAULT 0,
                      last_return INTEGER NOT NULL DEFAULT 0
                    )""");
            }
            return true;
        } catch (Exception e) {
            log.severe("Falha ao abrir soulbind.db: " + e.getMessage());
            return false;
        }
    }

    public void close() {
        try { if (db != null) db.close(); } catch (Exception ignored) {}
    }

    public boolean insert(BindRecord r) {
        String sql = "INSERT INTO binds(id,owner,owner_name,state,generation,slot,snapshot,created_at,updated_at)"
            + " VALUES(?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = db.prepareStatement(sql)) {
            ps.setString(1, r.id);
            ps.setString(2, r.owner.toString());
            ps.setString(3, r.ownerName);
            ps.setString(4, r.state.name());
            ps.setInt(5, r.generation);
            ps.setInt(6, r.slot);
            ps.setBytes(7, r.snapshot);
            ps.setLong(8, r.createdAt);
            ps.setLong(9, r.updatedAt);
            return ps.executeUpdate() == 1;
        } catch (Exception e) {
            log.warning("Falha ao gravar vínculo " + r.id + ": " + e.getMessage());
            return false;
        }
    }

    public boolean update(BindRecord r) {
        r.updatedAt = System.currentTimeMillis();
        String sql = "UPDATE binds SET owner_name=?,state=?,generation=?,slot=?,snapshot=?,updated_at=? WHERE id=?";
        try (PreparedStatement ps = db.prepareStatement(sql)) {
            ps.setString(1, r.ownerName);
            ps.setString(2, r.state.name());
            ps.setInt(3, r.generation);
            ps.setInt(4, r.slot);
            ps.setBytes(5, r.snapshot);
            ps.setLong(6, r.updatedAt);
            ps.setString(7, r.id);
            return ps.executeUpdate() == 1;
        } catch (Exception e) {
            log.warning("Falha ao atualizar vínculo " + r.id + ": " + e.getMessage());
            return false;
        }
    }

    public boolean delete(String id) {
        try (PreparedStatement ps = db.prepareStatement("DELETE FROM binds WHERE id=?")) {
            ps.setString(1, id);
            return ps.executeUpdate() == 1;
        } catch (Exception e) {
            log.warning("Falha ao apagar vínculo " + id + ": " + e.getMessage());
            return false;
        }
    }

    public BindRecord byId(String id) {
        try (PreparedStatement ps = db.prepareStatement("SELECT * FROM binds WHERE id=?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        } catch (Exception e) {
            log.warning("Falha ao ler vínculo " + id + ": " + e.getMessage());
            return null;
        }
    }

    public List<BindRecord> byOwner(UUID owner) {
        List<BindRecord> out = new ArrayList<>();
        try (PreparedStatement ps = db.prepareStatement(
                "SELECT * FROM binds WHERE owner=? ORDER BY created_at")) {
            ps.setString(1, owner.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(read(rs));
            }
        } catch (Exception e) {
            log.warning("Falha ao listar vínculos de " + owner + ": " + e.getMessage());
        }
        return out;
    }

    public int countByOwner(UUID owner) {
        try (PreparedStatement ps = db.prepareStatement(
                "SELECT COUNT(*) FROM binds WHERE owner=? AND state<>'BROKEN'")) {
            ps.setString(1, owner.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }

    private BindRecord read(ResultSet rs) throws Exception {
        BindRecord.State state;
        try { state = BindRecord.State.valueOf(rs.getString("state")); }
        catch (Exception e) { state = BindRecord.State.PENDING; }
        return new BindRecord(
            rs.getString("id"),
            UUID.fromString(rs.getString("owner")),
            rs.getString("owner_name"),
            state,
            rs.getInt("generation"),
            rs.getInt("slot"),
            rs.getBytes("snapshot"),
            rs.getLong("created_at"),
            rs.getLong("updated_at"));
    }

    // ---------- cooldowns ----------

    public long lastUnbind(UUID uuid) { return cooldown(uuid, "last_unbind"); }
    public long lastReturn(UUID uuid) { return cooldown(uuid, "last_return"); }

    private long cooldown(UUID uuid, String column) {
        try (PreparedStatement ps = db.prepareStatement(
                "SELECT " + column + " FROM cooldowns WHERE uuid=?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }

    public void markUnbind(UUID uuid) { mark(uuid, "last_unbind"); }
    public void markReturn(UUID uuid) { mark(uuid, "last_return"); }

    private void mark(UUID uuid, String column) {
        String sql = "INSERT INTO cooldowns(uuid," + column + ") VALUES(?,?)"
            + " ON CONFLICT(uuid) DO UPDATE SET " + column + "=excluded." + column;
        try (PreparedStatement ps = db.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setLong(2, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (Exception e) {
            log.warning("Falha ao gravar cooldown: " + e.getMessage());
        }
    }
}
