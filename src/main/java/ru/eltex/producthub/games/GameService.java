package ru.eltex.producthub.games;

import java.util.Arrays;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;

@Service
public class GameService {
    private final JdbcTemplate db;
    public GameService(JdbcTemplate db) { this.db = db; }
    public enum Game { TETRIS, SNAKE, RACING }
    public record Entry(String name, long score) { }

    private void check(HubUserDetails user) {
        if (user == null || user.getRoles().stream().noneMatch(r -> Arrays.asList(Role.INTERNAL).contains(r.name()))) {
            throw new AccessDeniedException("Access denied");
        }
    }

    @Transactional
    public void save(Game game, long score, HubUserDetails user) {
        check(user);
        if (game == null || score < 0 || score > 1000000000L) throw new IllegalArgumentException("Invalid score");
        db.queryForObject("select id from app_user where id = ? for update", Long.class, user.getId());
        int updated = db.update("update game_score set score = ? where user_id = ? and game = ? and score < ?", score, user.getId(), game.name(), score);
        if (updated == 0) {
            Integer count = db.queryForObject("select count(*) from game_score where user_id = ? and game = ?", Integer.class, user.getId(), game.name());
            if (count != null && count == 0) db.update("insert into game_score (user_id, game, score) values (?, ?, ?)", user.getId(), game.name(), score);
        }
    }

    @Transactional(readOnly = true)
    public List<Entry> leaderboard(Game game, HubUserDetails user) {
        check(user);
        return db.query("select u.full_name, s.score from game_score s join app_user u on u.id = s.user_id where s.game = ? and u.active = true order by s.score desc, u.full_name, u.id", (rs, n) -> new Entry(rs.getString(1), rs.getLong(2)), game.name());
    }
}
