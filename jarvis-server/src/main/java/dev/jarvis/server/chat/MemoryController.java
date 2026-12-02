package dev.jarvis.server.chat;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/memories")
class MemoryController {
    private final MemoryStore store;

    MemoryController(MemoryStore store) { this.store = store; }

    record Request(String kind, String content) {}

    record Enabled(boolean enabled) {}

    private static UUID owner(Authentication a) { return UUID.fromString(a.getName()); }

    @GetMapping MemoryStore.View view(Authentication a) { return store.view(owner(a)); }

    @PostMapping MemoryStore.Item add(Authentication a, @RequestBody Request body) {
        return store.add(owner(a), body.kind(), body.content());
    }

    @PutMapping("/{id}") MemoryStore.Item update(Authentication a, @PathVariable UUID id, @RequestBody Request body) {
        return store.update(owner(a), id, body.kind(), body.content());
    }

    @DeleteMapping("/{id}") void delete(Authentication a, @PathVariable UUID id) { store.delete(owner(a), id); }

    @DeleteMapping void clear(Authentication a) { store.clear(owner(a)); }

    @PutMapping("/enabled") Enabled enabled(Authentication a, @RequestBody Enabled body) {
        return new Enabled(store.setEnabled(owner(a), body.enabled()));
    }
}
