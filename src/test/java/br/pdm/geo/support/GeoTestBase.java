package br.pdm.geo.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Base dos ITs com Redis no ar. Limpa banco, Redis e stubs antes de cada teste. */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class GeoTestBase {

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected StringRedisTemplate redis;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestInfra.register(r, TestInfra.redisUrl());
    }

    @BeforeEach
    void resetInfra() {
        jdbc.update("TRUNCATE agg_cell_day, processed_event");
        redis.execute((RedisCallback<Object>) c -> {
            c.serverCommands().flushAll();
            return null;
        });
        TestInfra.WIREMOCK.resetAll();
        TestInfra.serveJwks(TestInfra.JWK);
    }
}
