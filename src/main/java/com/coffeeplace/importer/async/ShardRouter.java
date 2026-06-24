package com.coffeeplace.importer.async;

import java.util.List;
import java.util.UUID;

public final class ShardRouter {
    private final List<ShardConfig> shards;

    public ShardRouter(List<ShardConfig> shards) {
        if (shards == null || shards.size() < 2) {
            throw new IllegalArgumentException("At least two database shards are required");
        }
        this.shards = List.copyOf(shards);
    }

    public int shardIndex(UUID requestId) {
        return Math.floorMod(requestId.hashCode(), shards.size());
    }

    public ShardConfig shard(UUID requestId) {
        return shards.get(shardIndex(requestId));
    }

    public ShardConfig shard(int index) {
        return shards.get(index);
    }

    public int size() {
        return shards.size();
    }
}
