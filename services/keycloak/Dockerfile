# syntax=docker/dockerfile:1.7

# The image carries the login theme and the identity-provider patcher only. The realm JSON is
# mounted at run time into /opt/keycloak/data/import/ and imported on the first start.
#
# The container runs with a read-only root filesystem given writable mounts at /tmp,
# /opt/keycloak/data and /home/keycloak.

FROM quay.io/keycloak/keycloak:26.1 AS builder

# Pre-bundle the postgres feature so the runtime image doesn't need to rebuild on every boot.
# Anything else (metrics, health) is on by default.
ENV KC_DB=postgres
ENV KC_HEALTH_ENABLED=true
ENV KC_METRICS_ENABLED=true

WORKDIR /opt/keycloak

# Custom login theme (Arguslog dark + brand green), selected by the realm's loginTheme="arguslog".
# Inherits all templates from parent=keycloak; we only ship CSS + logo so future KC upgrades don't
# require keeping FreeMarker templates in sync.
# --chown is mandatory: the Keycloak image runs `kc.sh build` as uid 1000 (keycloak user) and
# COPY without ownership would land files as root, which the keycloak user can't read at
# runtime (and possibly fails the build pass too).
COPY --chown=1000:0 services/keycloak/themes/arguslog /opt/keycloak/themes/arguslog

RUN /opt/keycloak/bin/kc.sh build && mkdir /tmp/keycloak-home

FROM quay.io/keycloak/keycloak:26.1 AS runtime
COPY --from=builder /opt/keycloak/ /opt/keycloak/
COPY --from=builder --chown=1000:0 /tmp/keycloak-home/ /home/keycloak/

# Social-login (GitHub / Google) IdP patcher — runs from the entrypoint AFTER kc.sh starts.
# Realm imports only happen on first boot; this script is the authoritative way to keep
# long-running prod realms in sync with the env-var-supplied OAuth credentials. See
# SELF_HOSTING.md for the env-var contract.
#
# The script uses /opt/keycloak/bin/kcadm.sh (bundled with the image) instead of curl + jq —
# Keycloak 26.x dropped the UBI-minimal base in favor of a slimmer image with no package
# manager, so installing extra tooling at build time is no longer an option. kcadm.sh is
# Keycloak's own admin CLI; it talks to the same Admin REST API and is the documented way
# to script realm operations from within the container.
COPY --chown=1000:0 services/keycloak/configure-idps.sh /opt/keycloak/configure-idps.sh
COPY --chown=1000:0 services/keycloak/entrypoint.sh     /opt/keycloak/entrypoint.sh

# The services check each token's issuer against the address KC_HOSTNAME produces, so this value
# matters: set it to the public auth address of the environment.
ENV HOME=/home/keycloak
ENV KC_DB=postgres
ENV KC_HOSTNAME_STRICT=false
ENV KC_HTTP_ENABLED=true
ENV KC_PROXY_HEADERS=xforwarded
ENV KC_HEALTH_ENABLED=true
ENV KC_METRICS_ENABLED=true

# Theme static-resource Cache-Control max-age. Default is 2592000s (30 days) which is great
# for performance but disastrous for theme updates: the resource URL hash (`/resources/{ver}/`)
# is build-time-stable for a given KC version, so CDNs (Cloudflare in front of arguslog.org)
# cache the SAME URL for 30 days across multiple deploys → users keep seeing the old CSS.
# 3600s (1 hour) is a safety net: even if an operator skips the explicit `make
# purge-keycloak-cache` step, every browser/CDN auto-refreshes within an hour. The Makefile
# target stays the primary path for instant-feedback theme updates.
ENV KC_SPI_THEME_STATIC_MAX_AGE=3600

EXPOSE 8080

# Numeric so that runAsNonRoot can be verified without reading the image's passwd file.
USER 1000:0

# Entrypoint runs the IdP patcher in the background, then exec's kc.sh in the foreground so
# SIGTERM from `docker stop` / a pod shutdown propagates directly to Keycloak.
ENTRYPOINT ["/opt/keycloak/entrypoint.sh"]
