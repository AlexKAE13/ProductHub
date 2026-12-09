package ru.eltex.producthub.crm.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ru.eltex.producthub.crm.service.CompanyMapService;
import ru.eltex.producthub.crm.service.CompanyMapService.Document;
import ru.eltex.producthub.crm.service.CompanyMapService.Kind;
import ru.eltex.producthub.scheme.service.SchemeGraph.Diagram;
import ru.eltex.producthub.security.HubUserDetails;

@RestController
@RequestMapping("/crm/companies/{id}/maps/{kind}")
public class CompanyMapController {

    public record Save(@NotNull @PositiveOrZero Long version, @NotNull @Valid Diagram diagram) {
    }

    public record Revision(long version) {
    }

    private final CompanyMapService maps;

    public CompanyMapController(CompanyMapService maps) {
        this.maps = maps;
    }

    @GetMapping
    public ResponseEntity<Document> get(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                                        @PathVariable Kind kind, @RequestParam(defaultValue = "company") String context) {
        return privateResponse(maps.get(user, id, kind, context));
    }

    @PutMapping
    public ResponseEntity<Revision> save(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                                         @PathVariable Kind kind, @RequestParam(defaultValue = "company") String context,
                                         @Valid @RequestBody Save body) {
        return privateResponse(new Revision(maps.save(user, id, kind, context, body.version(), body.diagram())));
    }

    private static <T> ResponseEntity<T> privateResponse(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
