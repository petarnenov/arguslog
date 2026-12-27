#!/usr/bin/env bash
# Settings of a service that runs on the host against the development cluster, where they differ from
# the service's own defaults. Sourced by the Makefile and mprocs.yaml; a value already set wins.
# The values are the fixed development credentials of infra/helm/arguslog/templates/bundled.

export R2_ACCESS_KEY="${R2_ACCESS_KEY:-arguslog}"
export R2_SECRET_KEY="${R2_SECRET_KEY:-dev-only-object-storage}"
