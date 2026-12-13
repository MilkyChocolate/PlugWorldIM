FROM postgres:16-alpine@sha256:38fc304aa5b136f221507ef048367b45c83eb46f171b72bb944de128966a79d6
USER root
RUN apk add --no-cache python3
WORKDIR /work
COPY contracts/database/migrate.py contracts/database/provision_roles.py contracts/database/roles.sql /work/contracts/database/
COPY contracts/database/migrations /work/contracts/database/migrations
COPY deploy/migrate-entrypoint.py /work/deploy/migrate-entrypoint.py
USER 10001:10001
ENTRYPOINT ["python3", "/work/deploy/migrate-entrypoint.py"]
