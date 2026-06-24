package com.coffeeplace.importer.async;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ShardRouterTest {
    private final ShardRouter router = new ShardRouter(List.of(
            shard("shard-0", 5433),
            shard("shard-1", 5434),
            shard("shard-2", 5435)
    ));

    @Test
    void routesTheSameRequestToTheSameShard() {
        UUID requestId = UUID.fromString("11111111-2222-3333-4444-555555555555");

        int first = router.shardIndex(requestId);
        int second = router.shardIndex(requestId);

        assertEquals(first, second);
        assertEquals(router.shard(first), router.shard(requestId));
    }

    @Test
    void requiresMoreThanOneShard() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new ShardRouter(List.of(shard("only", 5432)))
        );
    }

    private static ShardConfig shard(String name, int port) {
        return new ShardConfig(
                name,
                "jdbc:postgresql://localhost:" + port + "/coffee",
                "coffee",
                "coffee"
        );
    }
}
