package com.travelplan.booking.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.bootstrap.DefaultBootstrapContext;
import org.springframework.boot.context.config.ConfigDataLocation;
import org.springframework.boot.context.config.ConfigDataLocationResolverContext;
import org.springframework.boot.context.config.Profiles;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.cloud.vault.config.SecretBackendMetadata;
import org.springframework.cloud.vault.config.VaultConfigLocation;

// Same setup as Spring Cloud Vault's own VaultConfigDataLocationResolverUnitTests.
class PathOnlyVaultConfigDataLocationResolverTest {

    private final ConfigDataLocationResolverContext context = mock(ConfigDataLocationResolverContext.class);
    private final Profiles profiles = mock(Profiles.class);
    private final PathOnlyVaultConfigDataLocationResolver resolver = new PathOnlyVaultConfigDataLocationResolver();

    @BeforeEach
    void setUp() {
        when(context.getBootstrapContext()).thenReturn(new DefaultBootstrapContext());
        when(context.getBinder()).thenReturn(new Binder());
    }

    @Test
    void vaultGetsThePathOnlyAndThePrefixStaysOnTheProperties() {
        SecretBackendMetadata metadata = resolve("vault://secret/booking/db?prefix=spring.datasource.");

        assertThat(metadata.getPath()).isEqualTo("secret/booking/db");
        assertThat(metadata.getPropertyTransformer().transformProperties(Map.of("username", "user_svc")))
                .containsEntry("spring.datasource.username", "user_svc");
    }

    @Test
    void locationWithoutQueryIsLeftAsIs() {
        SecretBackendMetadata metadata = resolve("vault://secret/booking/jwt");

        assertThat(metadata.getPath()).isEqualTo("secret/booking/jwt");
        assertThat(metadata.getPropertyTransformer().transformProperties(Map.of("key", "v"))).containsEntry("key", "v");
    }

    @Test
    void optionalFlagIsKept() {
        List<VaultConfigLocation> locations = resolver.resolveProfileSpecific(context,
                ConfigDataLocation.of("optional:vault://secret/booking/db?prefix=spring.datasource."), profiles);

        assertThat(locations).singleElement().satisfies(location -> assertThat(location.isOptional()).isTrue());
    }

    private SecretBackendMetadata resolve(String location) {
        List<VaultConfigLocation> locations = resolver.resolveProfileSpecific(context, ConfigDataLocation.of(location),
                profiles);
        assertThat(locations).hasSize(1);
        return locations.getFirst().getSecretBackendMetadata();
    }
}
