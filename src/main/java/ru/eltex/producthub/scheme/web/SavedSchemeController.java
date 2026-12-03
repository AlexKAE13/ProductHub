package ru.eltex.producthub.scheme.web;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ru.eltex.producthub.scheme.service.SavedSchemeService;
import ru.eltex.producthub.scheme.service.SavedSchemeService.Detail;
import ru.eltex.producthub.scheme.service.SavedSchemeService.Summary;
import ru.eltex.producthub.scheme.service.SchemeGraph;
import ru.eltex.producthub.security.HubUserDetails;

@RestController
@RequestMapping("/scheme-builder/saved")
public class SavedSchemeController {

    public record CreateRequest(
            @NotBlank @Size(max = 120) String name,
            @NotNull @Pattern(regexp = "[0-9a-f]{32}") String key,
            @NotNull @Valid SchemeGraph graph) {
    }

    public record SaveRequest(
            @NotNull @PositiveOrZero Long version,
            @NotNull @Valid SchemeGraph graph) {
    }

    public record RenameRequest(
            @NotBlank @Size(max = 120) String name,
            @NotNull @PositiveOrZero Long version) {
    }

    private final SavedSchemeService service;

    public SavedSchemeController(SavedSchemeService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<List<Summary>> list(@AuthenticationPrincipal HubUserDetails user) {
        return privateResponse(service.list(user));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Detail> get(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id) {
        return privateResponse(service.get(user, id));
    }

    @PostMapping
    public ResponseEntity<Summary> create(@AuthenticationPrincipal HubUserDetails user,
                                          @Valid @RequestBody CreateRequest request) {
        return privateResponse(service.create(user, request.key(), request.name(), request.graph()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Summary> save(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                                        @Valid @RequestBody SaveRequest request) {
        return privateResponse(service.save(user, id, request.version(), request.graph()));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<Summary> rename(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                                          @Valid @RequestBody RenameRequest request) {
        return privateResponse(service.rename(user, id, request.version(), request.name()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> remove(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                                       @RequestParam long version) {
        service.remove(user, id, version);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler({OptimisticLockingFailureException.class, DataIntegrityViolationException.class})
    public ResponseEntity<Void> conflict() {
        return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore()).build();
    }

    private static <T> ResponseEntity<T> privateResponse(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
