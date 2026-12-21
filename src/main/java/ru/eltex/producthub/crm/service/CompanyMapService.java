package ru.eltex.producthub.crm.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.crm.domain.CrmData.Company;
import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.CrmData.Site;
import ru.eltex.producthub.crm.domain.DealData.Deal;
import ru.eltex.producthub.crm.repo.CompanyMapRepository;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.crm.repo.DealRepository;
import ru.eltex.producthub.crm.repo.DealRepository.MapDeal;
import ru.eltex.producthub.scheme.service.SchemeGraph;
import ru.eltex.producthub.scheme.service.SchemeGraph.Block;
import ru.eltex.producthub.scheme.service.SchemeGraph.Diagram;
import ru.eltex.producthub.scheme.service.SchemeGraph.Link;
import ru.eltex.producthub.security.HubUserDetails;

import tools.jackson.databind.json.JsonMapper;

@Service
@Transactional(readOnly = true)
public class CompanyMapService {

    public enum Kind {
        STRUCTURE, PEOPLE
    }

    public record Source(String key, String kind, String title, String detail, String unit, List<Long> siteIds,
                         String email, String phone) {
        Source(String key, String kind, String title, String detail, String unit, List<Long> siteIds) {
            this(key, kind, title, detail, unit, siteIds, "", "");
        }
    }

    public record Document(long version, Diagram diagram, List<Source> sources, List<Site> sites, List<MapDeal> deals) {
    }

    private record MapContext(List<Source> sources, List<Site> sites, Long site) {
    }

    private static final String COMPANY = "company";
    private static final Diagram EMPTY = new Diagram(List.of(), List.of());

    private final CrmAccess access;
    private final CrmRepository companies;
    private final DealRepository deals;
    private final CompanyMapRepository maps;
    private final JsonMapper json;

    public CompanyMapService(CrmAccess access, CrmRepository companies, DealRepository deals,
                             CompanyMapRepository maps, JsonMapper json) {
        this.access = access;
        this.companies = companies;
        this.deals = deals;
        this.maps = maps;
        this.json = json;
    }

    public Document get(HubUserDetails user, long id, Kind kind, String contextKey) {
        Scope scope = access.require(user);
        Company company = visible(scope, id);
        MapContext context = context(scope, company, kind, contextKey);
        var saved = maps.find(id, kind.name(), contextKey);
        Diagram diagram = saved.map(row -> json.readValue(row.diagram(), Diagram.class))
                .map(map -> kind == Kind.PEOPLE ? withContacts(map, context) : map)
                .orElseGet(() -> starter(kind, context));
        return new Document(saved.map(CompanyMapRepository.Saved::version).orElse(0L),
                diagram, context.sources(), context.sites(), deals.companyMapDeals(scope, id));
    }

    /** Офисы, филиалы и площадки, нарисованные на схеме структуры, но не заведенные в карточке компании. */
    public record DrawnSites(int count, List<String> titles) {
    }

    private static final Set<String> SITE_KINDS = Set.of("office", "branch", "site");

    /**
     * Схема "Структура" хранится отдельно от списка площадок: блок схемы может быть привязан к площадке карточки
     * (source = site:id), а может быть просто нарисован. Обзор показывает только площадки карточки, поэтому
     * нарисованные блоки считаются отдельно, чтобы обзор мог объяснить расхождение.
     */
    public DrawnSites drawnOnlySites(HubUserDetails user, long id) {
        Scope scope = access.require(user);
        visible(scope, id);
        List<String> titles = maps.find(id, Kind.STRUCTURE.name(), COMPANY)
                .map(row -> json.readValue(row.diagram(), Diagram.class))
                .map(map -> map.blocks().stream()
                        .filter(b -> b.source() == null && SITE_KINDS.contains(b.kind()))
                        .map(Block::title).toList())
                .orElse(List.of());
        return new DrawnSites(titles.size(), titles.stream().limit(5).toList());
    }

    public List<MapDeal> activeDeals(HubUserDetails user, long id) {
        Scope scope = access.require(user);
        visible(scope, id);
        return deals.activeCompanyDeals(scope, id);
    }

    @Transactional
    public long save(HubUserDetails user, long id, Kind kind, String contextKey, long expected, Diagram diagram) {
        Scope scope = access.require(user);
        visible(scope, id);
        companies.lock(id);
        Company company = visible(scope, id);
        MapContext context = context(scope, company, kind, contextKey);
        SchemeGraph graph = kind == Kind.STRUCTURE ? new SchemeGraph(diagram, EMPTY) : new SchemeGraph(EMPTY, diagram);
        Set<String> allowed = new HashSet<>(context.sources().stream().map(Source::key).toList());
        if (!graph.hasValidReferences() || !diagram.blocks().stream().allMatch(block ->
                block.source() == null || (!"group".equals(block.kind()) && allowed.remove(block.source())))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        long current = maps.find(id, kind.name(), contextKey).map(CompanyMapRepository.Saved::version).orElse(0L);
        if (expected != current) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        String payload = json.writeValueAsString(diagram);
        if (current == 0) {
            maps.insert(id, kind.name(), contextKey, payload);
        } else {
            maps.update(id, kind.name(), contextKey, payload, current + 1);
        }
        return current + 1;
    }

    private Company visible(Scope scope, long id) {
        return companies.company(scope, id).orElseThrow(CompanyMapService::notFound);
    }

    private MapContext context(Scope scope, Company company, Kind kind, String key) {
        long id = company.id();
        if (kind == Kind.STRUCTURE && !COMPANY.equals(key)) {
            throw notFound();
        }
        List<Site> sites = companies.sites(id);
        Long site = switch (key.split(":", 2)[0]) {
            case COMPANY -> {
                if (!COMPANY.equals(key)) {
                    throw notFound();
                }
                yield null;
            }
            case "site" -> sites.stream().filter(s -> key.equals("site:" + s.id())).map(Site::id)
                    .findFirst().orElseThrow(CompanyMapService::notFound);
            case "deal" -> contextDeal(scope, id, key).siteId();
            default -> throw notFound();
        };
        List<Source> sources = kind == Kind.STRUCTURE ? organization(company, sites) : people(id);
        return new MapContext(sources, sites, site);
    }

    private Deal contextDeal(Scope scope, long company, String key) {
        if (!key.matches("deal:[1-9][0-9]{0,18}")) {
            throw notFound();
        }
        try {
            return deals.find(scope, Long.parseLong(key.substring("deal:".length())))
                    .filter(deal -> deal.companyId() == company)
                    .orElseThrow(CompanyMapService::notFound);
        } catch (NumberFormatException ignored) {
            throw notFound();
        }
    }

    private List<Source> organization(Company company, List<Site> sites) {
        var items = new ArrayList<Source>();
        items.add(new Source("company:" + company.id(), "head", company.name(), "", "", List.of()));
        for (var entry : companies.legalEntities(company.id())) {
            items.add(new Source("legal:" + entry.id(), "legal", entry.name(),
                    entry.identifierType() + " " + entry.identifierNumber(), "", List.of()));
        }
        for (Site site : sites) {
            items.add(new Source("site:" + site.id(), site.kind().name().equals("BRANCH") ? "branch" : "site",
                    site.name(), site.city(), "", List.of()));
        }
        return items;
    }

    private List<Source> people(long id) {
        return companies.contacts(null, id).stream()
                .map(contact -> new Source("contact:" + contact.id(), "person", contact.name(), contact.position(),
                        contact.sites().size() == 1 ? contact.sites().getFirst().name() : "",
                        contact.sites().stream().map(Site::id).toList(), contact.email(), contact.phone()))
                .toList();
    }

    /** Контакты, которые относятся к выбранному контексту карты ЛПР: вся компания или одна площадка. */
    private static List<Source> contextPeople(MapContext context) {
        return context.site() == null ? context.sources()
                : context.sources().stream().filter(source -> source.siteIds().contains(context.site())).toList();
    }

    /**
     * Сохраненная карта ЛПР дополняется контактами из карточки клиента, которых на ней еще нет, а почта и телефон
     * привязанных контактов берутся из карточки. Новые блоки ставятся рядами под уже размещенными.
     */
    private Diagram withContacts(Diagram saved, MapContext context) {
        Map<String, Source> sources = new HashMap<>();
        context.sources().forEach(source -> sources.put(source.key(), source));
        var blocks = new ArrayList<Block>(saved.blocks().size());
        Set<String> placed = new HashSet<>();
        long nextId = 1;
        double bottom = 0;
        for (Block block : saved.blocks()) {
            Source source = block.source() == null ? null : sources.get(block.source());
            blocks.add(source == null ? block : block.withContacts(blank(source.email()), blank(source.phone())));
            if (block.source() != null) {
                placed.add(block.source());
            }
            nextId = Math.max(nextId, Long.parseLong(block.id()) + 1);
            bottom = Math.max(bottom, block.y() + 140);
        }
        for (Link link : saved.links()) {
            nextId = Math.max(nextId, Long.parseLong(link.id()) + 1);
        }
        int added = 0;
        for (Source source : contextPeople(context)) {
            if (placed.contains(source.key()) || blocks.size() >= 500) {
                continue;
            }
            blocks.add(person(Long.toString(nextId++), source, 28 + (added % 3) * 312, bottom + (added / 3) * 140));
            added++;
        }
        return added == 0 && blocks.equals(saved.blocks()) ? saved : new Diagram(blocks, saved.links());
    }

    private static Block person(String id, Source source, double x, double y) {
        return new Block(id, source.kind(), clip(source.title()), clip(source.detail()), "", "", clip(source.unit()),
                x, y, source.key(), null, null, blank(source.email()), blank(source.phone()));
    }

    private static String blank(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private Diagram starter(Kind kind, MapContext context) {
        List<Source> sources = kind == Kind.PEOPLE ? contextPeople(context) : context.sources();
        var blocks = new ArrayList<Block>();
        var links = new ArrayList<Link>();
        for (int i = 0; i < Math.min(sources.size(), 500); i++) {
            Source source = sources.get(i);
            String key = Integer.toString(i + 1);
            double x = kind == Kind.STRUCTURE && i == 0 ? 340 : 28 + ((kind == Kind.STRUCTURE ? i - 1 : i) % 3) * 312;
            double y = kind == Kind.STRUCTURE && i == 0 ? 28 : (kind == Kind.STRUCTURE ? 166 : 28)
                    + ((kind == Kind.STRUCTURE ? i - 1 : i) / 3) * 140;
            blocks.add(kind == Kind.PEOPLE ? person(key, source, x, y)
                    : new Block(key, source.kind(), clip(source.title()), clip(source.detail()), "", "",
                    clip(source.unit()), x, y, source.key()));
            if (kind == Kind.STRUCTURE && i > 0) {
                links.add(new Link(Integer.toString(i + 501), "1", key, ""));
            }
        }
        return new Diagram(blocks, links);
    }

    private static String clip(String value) {
        if (value.length() <= 160) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(159)) ? 159 : 160;
        return value.substring(0, end);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
