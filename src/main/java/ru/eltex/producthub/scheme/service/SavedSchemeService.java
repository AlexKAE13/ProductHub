package ru.eltex.producthub.scheme.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.scheme.domain.SavedScheme;
import ru.eltex.producthub.scheme.repo.SavedSchemeRepository;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;

import tools.jackson.databind.json.JsonMapper;

@Service
@Transactional(readOnly = true)
public class SavedSchemeService {

    public record Summary(Long id, String name, Instant updatedAt, long version) {
    }

    public record Detail(Summary scheme, SchemeGraph graph) {
    }

    private final SavedSchemeRepository schemes;
    private final JsonMapper json;

    public SavedSchemeService(SavedSchemeRepository schemes, JsonMapper json) {
        this.schemes = schemes;
        this.json = json;
    }

    public List<Summary> list(HubUserDetails user) {
        return schemes.findByOwnerIdAndDeletedFalseOrderByUpdatedAtDescIdDesc(owner(user), Summary.class);
    }

    public Detail get(HubUserDetails user, long id) {
        SavedScheme scheme = ownedScheme(user, id);
        return new Detail(summary(scheme), json.readValue(scheme.getGraphJson(), SchemeGraph.class));
    }

    @Transactional
    public Summary create(HubUserDetails user, String key, String name, SchemeGraph graph) {
        Long owner = owner(user);
        String title = name.strip();
        String graphJson = checkedGraph(graph);
        var existing = schemes.findByOwnerIdAndCreationKey(owner, key);
        if (existing.isPresent()) {
            SavedScheme scheme = existing.get();
            if (scheme.isDeleted() || !scheme.getName().equals(title) || !scheme.getGraphJson().equals(graphJson)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
            return summary(scheme);
        }
        return summary(schemes.saveAndFlush(new SavedScheme(owner, key, title, graphJson, now())));
    }

    @Transactional
    public Summary save(HubUserDetails user, long id, long version, SchemeGraph graph) {
        SavedScheme scheme = ownedScheme(user, id);
        requireVersion(scheme, version);
        scheme.save(checkedGraph(graph), now());
        schemes.flush();
        return summary(scheme);
    }

    @Transactional
    public Summary rename(HubUserDetails user, long id, long version, String name) {
        SavedScheme scheme = ownedScheme(user, id);
        requireVersion(scheme, version);
        scheme.rename(name.strip(), now());
        schemes.flush();
        return summary(scheme);
    }

    @Transactional
    public void remove(HubUserDetails user, long id, long version) {
        SavedScheme scheme = ownedScheme(user, id);
        requireVersion(scheme, version);
        scheme.remove(now());
        schemes.flush();
    }

    private SavedScheme ownedScheme(HubUserDetails user, long id) {
        return schemes.findByIdAndOwnerIdAndDeletedFalse(id, owner(user))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static Long owner(HubUserDetails user) {
        if (user == null || user.getId() == null
                || Arrays.stream(Role.INTERNAL).noneMatch(role -> user.getRoles().contains(Role.valueOf(role)))) {
            throw new AccessDeniedException("Internal account required");
        }
        return user.getId();
    }

    private static void requireVersion(SavedScheme scheme, long version) {
        if (scheme.getVersion() != version) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }

    private String checkedGraph(SchemeGraph graph) {
        if (!graph.hasValidReferences()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return json.writeValueAsString(graph);
    }

    private static Summary summary(SavedScheme scheme) {
        return new Summary(scheme.getId(), scheme.getName(), scheme.getUpdatedAt(), scheme.getVersion());
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
