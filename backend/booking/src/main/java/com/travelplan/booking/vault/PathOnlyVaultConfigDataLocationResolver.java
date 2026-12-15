package com.travelplan.booking.vault;

import java.util.List;
import org.springframework.boot.context.config.ConfigDataLocation;
import org.springframework.boot.context.config.ConfigDataLocationNotFoundException;
import org.springframework.boot.context.config.ConfigDataLocationResolverContext;
import org.springframework.boot.context.config.Profiles;
import org.springframework.cloud.vault.config.VaultConfigDataLocationResolver;
import org.springframework.cloud.vault.config.VaultConfigLocation;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.util.StringUtils;
import org.springframework.vault.core.util.PropertyTransformer;
import org.springframework.vault.core.util.PropertyTransformers;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Workaround for spring-cloud-vault gh-1033 (Spring Cloud Vault 5.1.0, Spring
 * Cloud 2026.0.0).
 * <p>
 * 5.1.0 sends the whole import, query included
 * ({@code secret/booking/db?prefix=spring.datasource.}), to Vault as the secret
 * path, and Spring Vault's KV v2 client rejects it. The upstream fix (commit
 * 15fe504, "Consider only the Vault path for backend metadata from config data
 * imports") is on main but not released. This resolver does the same: Vault
 * gets only the path, the {@code prefix} stays a property name prefix.
 * Registered first through META-INF/spring.factories.
 * <p>
 * Delete this class and its spring.factories entry once Spring Cloud ships the
 * fix (ADR-006).
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PathOnlyVaultConfigDataLocationResolver extends VaultConfigDataLocationResolver {

    @Override
    public List<VaultConfigLocation> resolveProfileSpecific(ConfigDataLocationResolverContext context,
            ConfigDataLocation location, Profiles profiles) throws ConfigDataLocationNotFoundException {

        // Always call the original: it also registers the Vault settings the loader
        // needs.
        List<VaultConfigLocation> resolved = super.resolveProfileSpecific(context, location, profiles);

        String value = location.getValue();
        if (!value.contains("?") || resolved.size() != 1) {
            return resolved;
        }

        String contextPath = value.substring(VaultConfigLocation.VAULT_PREFIX.length());
        while (contextPath.startsWith("/")) {
            contextPath = contextPath.substring(1);
        }
        UriComponents uri = UriComponentsBuilder.fromUriString(contextPath).build();
        String path = uri.getPath();
        if (!StringUtils.hasText(path)) {
            return resolved;
        }

        String prefix = uri.getQueryParams().getFirst("prefix");
        PropertyTransformer transformer = StringUtils.hasText(prefix)
                ? PropertyTransformers.propertyNamePrefix(prefix)
                : PropertyTransformers.noop();
        return List.of(new VaultConfigLocation(path, transformer, location.isOptional()));
    }
}
