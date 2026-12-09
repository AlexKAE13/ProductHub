package ru.eltex.producthub.scheme.service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SchemeGraph(@NotNull @Valid Diagram organization, @NotNull @Valid Diagram people) {

    private static final String ID = "[1-9][0-9]{0,14}";
    private static final Set<String> ORGANIZATION_KINDS = Set.of(
            "head", "branch", "office", "site", "department", "organization", "legal", "partner", "group");
    private static final double MAX_COORDINATE = 1_000_000;

    public record Diagram(
            @NotNull @Size(max = 500) List<@NotNull @Valid Block> blocks,
            @NotNull @Size(max = 1000) List<@NotNull @Valid Link> links) {
    }

    public record Block(
            @NotNull @Pattern(regexp = ID) String id,
            @NotBlank @Size(max = 20) String kind,
            @NotBlank @Size(max = 160) String title,
            @NotNull @Size(max = 160) String detail,
            @NotNull @Pattern(regexp = "(?:" + ID + ")?") String group,
            @NotNull @Pattern(regexp = "(?:" + ID + ")?") String unit,
            @NotNull @Size(max = 160) String manualUnit,
            @NotNull Double x,
            @NotNull Double y,
            @Pattern(regexp = "(?:company|legal|site|contact):[1-9][0-9]{0,18}") String source,
            @Size(max = 120) String role,
            @Pattern(regexp = "LOW|MEDIUM|HIGH") String influence,
            @Email @Size(max = 200) String email,
            @Size(max = 80) String phone) {

        public Block(String id, String kind, String title, String detail, String group, String unit,
                     String manualUnit, Double x, Double y) {
            this(id, kind, title, detail, group, unit, manualUnit, x, y, null);
        }

        public Block(String id, String kind, String title, String detail, String group, String unit,
                     String manualUnit, Double x, Double y, String source) {
            this(id, kind, title, detail, group, unit, manualUnit, x, y, source, null, null, null, null);
        }

        public Block withContacts(String email, String phone) {
            return new Block(id, kind, title, detail, group, unit, manualUnit, x, y, source, role, influence, email, phone);
        }
    }

    public record Link(
            @NotNull @Pattern(regexp = ID) String id,
            @NotNull @Pattern(regexp = ID) String from,
            @NotNull @Pattern(regexp = ID) String to,
            @NotNull @Size(max = 100) String label) {
    }

    public boolean hasValidReferences() {
        Set<String> ids = new HashSet<>();
        Map<String, String> units = new HashMap<>();
        for (Block block : organization.blocks) {
            units.put(block.id, block.kind);
        }
        return validDiagram(organization, units, ids, false) && validDiagram(people, units, ids, true);
    }

    private static boolean validDiagram(Diagram diagram, Map<String, String> units, Set<String> ids, boolean people) {
        Set<String> blockIds = new HashSet<>();
        for (Block block : diagram.blocks) {
            if (!ids.add(block.id) || !validCoordinate(block.x) || !validCoordinate(block.y)
                    || !validBlock(block, units, people)) {
                return false;
            }
            blockIds.add(block.id);
        }
        for (Link link : diagram.links) {
            if (!ids.add(link.id) || link.from.equals(link.to) || !blockIds.contains(link.from) || !blockIds.contains(link.to)) {
                return false;
            }
        }
        return true;
    }

    private static boolean validBlock(Block block, Map<String, String> units, boolean people) {
        if (people) {
            return "person".equals(block.kind) && block.group.isEmpty()
                    && (block.unit.isEmpty() || (units.containsKey(block.unit) && !"group".equals(units.get(block.unit))
                    && block.manualUnit.isEmpty()));
        }
        return block.role == null && block.influence == null && block.email == null && block.phone == null
                && ORGANIZATION_KINDS.contains(block.kind) && block.unit.isEmpty() && block.manualUnit.isEmpty()
                && (block.group.isEmpty() || (!"group".equals(block.kind) && "group".equals(units.get(block.group))));
    }

    private static boolean validCoordinate(double value) {
        return Math.abs(value) <= MAX_COORDINATE;
    }
}
