package ru.eltex.producthub.games;

import java.util.Map;

import jakarta.servlet.http.HttpSession;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.security.HubUserDetails;

@Controller
public class GameController {
    private static final String KEY = "gamesUnlockedUser";
    private final GameService games;
    public GameController(GameService games) { this.games = games; }
    private void requireUnlocked(HttpSession session, HubUserDetails user) {
        if (user == null || !user.getId().equals(session.getAttribute(KEY))) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    @PostMapping("/games/unlock")
    @ResponseBody
    public Map<String, Boolean> unlock(HttpSession session, @AuthenticationPrincipal HubUserDetails user) {
        if (user == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        session.setAttribute(KEY, user.getId());
        return Map.of("ok", true);
    }
    @GetMapping("/games")
    public String page(HttpSession session, @AuthenticationPrincipal HubUserDetails user, Model model) {
        requireUnlocked(session, user);
        model.addAttribute("activeMenu", "games");
        return "games/index";
    }
    @GetMapping("/games/leaderboard/{game}")
    @ResponseBody
    public Object leaderboard(@PathVariable GameService.Game game, HttpSession session, @AuthenticationPrincipal HubUserDetails user) {
        requireUnlocked(session, user);
        return games.leaderboard(game, user);
    }
    @PostMapping("/games/score")
    @ResponseBody
    public Map<String, Boolean> score(@RequestParam GameService.Game game, @RequestParam long score, HttpSession session, @AuthenticationPrincipal HubUserDetails user) {
        requireUnlocked(session, user);
        if (score < 0 || score > 1000000000L) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        games.save(game, score, user);
        return Map.of("ok", true);
    }
}
