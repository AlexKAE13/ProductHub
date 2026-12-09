package ru.eltex.producthub.games;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.security.HubUserDetailsService;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Transactional
class GameTest {
    @Autowired MockMvc mvc;
    @Autowired HubUserDetailsService users;
    @Autowired GameService games;

    @Test
    void unlockIsScopedToCurrentSessionAndUser() throws Exception {
        var product = users.loadUserByUsername("product");
        var sales = users.loadUserByUsername("sales");
        var session = new MockHttpSession();
        mvc.perform(get("/games").session(session).with(user(product))).andExpect(status().isForbidden());
        mvc.perform(post("/games/unlock").session(session).with(user(product)).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/games").session(session).with(user(product))).andExpect(status().isOk());
        mvc.perform(get("/games").session(session).with(user(sales))).andExpect(status().isForbidden());
        mvc.perform(get("/games").with(user(product))).andExpect(status().isForbidden());
    }

    @Test
    void leaderboardKeepsBestScorePerPlayerAndGame() {
        var product = users.loadUserByUsername("product");
        var sales = users.loadUserByUsername("sales");
        games.save(GameService.Game.TETRIS, 100, product);
        games.save(GameService.Game.TETRIS, 20, product);
        games.save(GameService.Game.TETRIS, 200, sales);
        games.save(GameService.Game.SNAKE, 7, product);
        var leaders = games.leaderboard(GameService.Game.TETRIS, product);
        assertEquals(2, leaders.size());
        assertEquals(200, leaders.get(0).score());
        assertEquals(100, leaders.get(1).score());
        assertEquals(7, games.leaderboard(GameService.Game.SNAKE, product).get(0).score());
    }
}
