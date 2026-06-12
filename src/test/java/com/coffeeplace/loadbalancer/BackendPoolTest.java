package com.coffeeplace.loadbalancer;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BackendPoolTest {
    private static final URI FIRST = URI.create("http://localhost:8081");
    private static final URI SECOND = URI.create("http://localhost:8082");
    private static final URI THIRD = URI.create("http://localhost:8083");

    @Test
    void selectsHealthyBackendsInRoundRobinOrder() {
        BackendPool pool = new BackendPool(List.of(FIRST, SECOND, THIRD));
        pool.setHealthy(FIRST, true);
        pool.setHealthy(SECOND, true);
        pool.setHealthy(THIRD, true);

        assertEquals(FIRST, pool.select());
        assertEquals(SECOND, pool.select());
        assertEquals(THIRD, pool.select());
        assertEquals(FIRST, pool.select());
    }

    @Test
    void excludesUnhealthyBackends() {
        BackendPool pool = new BackendPool(List.of(FIRST, SECOND));
        pool.setHealthy(FIRST, false);
        pool.setHealthy(SECOND, true);

        assertEquals(SECOND, pool.select());
        assertEquals(SECOND, pool.select());
    }

    @Test
    void returnsNullWhenEveryBackendIsUnhealthy() {
        BackendPool pool = new BackendPool(List.of(FIRST, SECOND));

        assertNull(pool.select());
    }
}
