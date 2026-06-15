package com.coffeeplace.importer.async;

public record ShardConfig(
        String name,
        String jdbcUrl,
        String username,
        String password
) {
    public ShardConfig {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Shard name must not be blank");
        }
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException("Shard must use a PostgreSQL JDBC URL");
        }
    }
}
