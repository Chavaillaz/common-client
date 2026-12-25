package com.chavaillaz.client.common;

import static java.lang.module.ModuleDescriptor.Requires.Modifier.STATIC;
import static java.lang.module.ModuleDescriptor.Requires.Modifier.TRANSITIVE;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.net.URISyntaxException;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Module")
class ModuleTest {

    @Test
    @DisplayName("Leaves the HTTP clients a module built on it does not use out of what it needs to compile")
    void testOptionalModules() throws URISyntaxException {
        Path library = Path.of(AbstractHttpClient.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        ModuleReference module = ModuleFinder.of(library).find("com.chavaillaz.client.common").orElseThrow();

        assertThat(module.descriptor().requires())
                .filteredOn(required -> required.modifiers().contains(STATIC))
                .isNotEmpty()
                .noneMatch(required -> required.modifiers().contains(TRANSITIVE));
    }

}
