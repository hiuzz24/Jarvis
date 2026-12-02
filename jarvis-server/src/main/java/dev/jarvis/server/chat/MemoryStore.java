package dev.jarvis.server.chat;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** The Owner's personal memories. Every method is scoped by owner; nothing is added without the Owner's request. */
@Service
class MemoryStore {
    static final int MAX_ITEMS = 50;
    private static final String ENABLED_KEY = "memory_enabled:";

    record Item(UUID id, String kind, String content, OffsetDateTime updatedAt) {}

    record View(boolean enabled, int limit, List<Item> items) {}

    private final JdbcClient jdbc;

    MemoryStore(JdbcClient jdbc) { this.jdbc = jdbc; }

    View view(UUID owner) {
        return new View(enabled(owner), MAX_ITEMS, list(owner, MAX_ITEMS));
    }

    boolean enabled(UUID owner) {
        return jdbc.sql("SELECT metadata_value FROM app_metadata WHERE metadata_key = ?").param(ENABLED_KEY + owner)
                .query(String.class).optional().map("true"::equals).orElse(true);
    }

    @Transactional
    boolean setEnabled(UUID owner, boolean enabled) {
        jdbc.sql("""
                INSERT INTO app_metadata (metadata_key, metadata_value) VALUES (?, ?)
                ON CONFLICT (metadata_key) DO UPDATE SET metadata_value = EXCLUDED.metadata_value
                """).params(ENABLED_KEY + owner, Boolean.toString(enabled)).update();
        return enabled;
    }

    List<Item> list(UUID owner, int limit) {
        return jdbc.sql("SELECT id, kind, content, updated_at FROM owner_memories WHERE owner_id = ? ORDER BY updated_at DESC LIMIT ?")
                .params(owner, limit).query(MemoryStore::read).list();
    }

    @Transactional
    Item add(UUID owner, String kind, String content) {
        var clean = clean(kind, content);
        var same = jdbc.sql("SELECT id FROM owner_memories WHERE owner_id = ? AND lower(content) = lower(?)")
                .params(owner, clean.content()).query(UUID.class).optional();
        if (same.isPresent()) return update(owner, same.get(), clean.kind(), clean.content());
        long count = jdbc.sql("SELECT count(*) FROM owner_memories WHERE owner_id = ?").param(owner).query(Long.class).single();
        if (count >= MAX_ITEMS) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đã đủ " + MAX_ITEMS + " ghi nhớ. Hãy xóa bớt trước khi thêm.");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO owner_memories (id, owner_id, kind, content) VALUES (?, ?, ?, ?)")
                .params(id, owner, clean.kind(), clean.content()).update();
        return get(owner, id);
    }

    @Transactional
    Item update(UUID owner, UUID id, String kind, String content) {
        var clean = clean(kind, content);
        int rows = jdbc.sql("UPDATE owner_memories SET kind = ?, content = ?, updated_at = clock_timestamp() WHERE id = ? AND owner_id = ?")
                .params(clean.kind(), clean.content(), id, owner).update();
        if (rows == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy ghi nhớ.");
        return get(owner, id);
    }

    @Transactional
    void delete(UUID owner, UUID id) {
        jdbc.sql("DELETE FROM owner_memories WHERE id = ? AND owner_id = ?").params(id, owner).update();
    }

    @Transactional
    void clear(UUID owner) {
        jdbc.sql("DELETE FROM owner_memories WHERE owner_id = ?").param(owner).update();
    }

    private Item get(UUID owner, UUID id) {
        return jdbc.sql("SELECT id, kind, content, updated_at FROM owner_memories WHERE id = ? AND owner_id = ?")
                .params(id, owner).query(MemoryStore::read).single();
    }

    private static MemoryRules.Clean clean(String kind, String content) {
        try {
            return MemoryRules.clean(kind, content);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, invalid.getMessage());
        }
    }

    private static Item read(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Item(rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("content"),
                rs.getObject("updated_at", OffsetDateTime.class));
    }
}
