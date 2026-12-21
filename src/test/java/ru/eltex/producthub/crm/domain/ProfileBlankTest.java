package ru.eltex.producthub.crm.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import ru.eltex.producthub.crm.domain.CrmData.Profile;

class ProfileBlankTest {

    private static Profile profile(String fullName, boolean archived) {
        return new Profile(fullName, "", "", "", "", "", "", "", "", "", false, "", archived, false, "", 0);
    }

    @Test
    void emptyProfileIsBlank() {
        assertThat(profile("", false).blank()).isTrue();
    }

    @Test
    void anyFieldOrFlagMakesProfileNotBlank() {
        assertThat(profile("ООО Ромашка", false).blank()).isFalse();
        assertThat(profile("", true).blank()).isFalse();
    }
}
