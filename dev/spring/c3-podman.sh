#!/usr/bin/env bash
# Private C3 preview only. Never switches the public proxy or touches a shared DB.
set -euo pipefail
umask 077
cd "$(dirname "$0")"
mode=${1:?choose smoke or stage}
op=${2:-status}
case "$mode" in smoke|stage) ;; *) exit 2;; esac
name=dotori-c3-$mode
db=$name-db
api=$name-api
net=$name-net
label=io.dotori.preview
owner="c3-1222-$mode"
pg=docker.io/library/postgres:17-alpine
jre=docker.io/library/eclipse-temurin:21-jre-alpine
psql_local() {
    podman exec -i -u postgres "$db" psql -X -qAt -v ON_ERROR_STOP=1 -U postgres -d dotori "$@"
}
owned() {
    test "$(podman inspect -f "{{index .Config.Labels \"$label\"}}" "$1")" = "$owner"
}
status() {
    owned "$db" && owned "$api" || return 1
    local addr
    addr="$(podman port "$api" 8080/tcp)"
    [[ "$addr" =~ ^127\.0\.0\.1:[0-9]+$ ]] || return 1
    curl --noproxy '*' -fsS --max-time 3 "http://$addr/actuator/health" | grep -q '"status":"UP"' || return 1
    echo "health=UP mode=$mode binding=loopback"
    for path in /v1/maps /v1/maps/com.korail.talk; do
        test "$(curl --noproxy '*' --max-time 3 -sS -o /dev/null -w '%{http_code}' "http://$addr$path")" = 401 || return 1
        echo "unauthenticated $path 401"
    done
    test "$(psql_local -c "SELECT has_table_privilege('dotori_ops_reader','ops.map_release','select')
         AND NOT has_table_privilege('dotori_ops_reader','ops.map_release','insert,update,delete')")" = t || return 1
    psql_local -c "SELECT 'published='||count(*) FROM ops.map_release"
    psql_local -c "SELECT 'read_access='||has_table_privilege('dotori_ops_reader','ops.map_release','select')||' write_access='||has_table_privilege('dotori_ops_reader','ops.map_release','insert,update,delete')"
}
case "$op" in
    status) status; exit;;
    clean)
        # No cleanup command exists for a persistent preview. Only remove our own disposable fixture.
        [ "$mode" = smoke ] || exit 2
        owned "$api"; owned "$db"
        test "$(podman volume inspect --format '{{index .Labels "io.dotori.preview"}}' "$db-data")" = "$owner"
        test "$(podman network inspect --format '{{index .Labels "io.dotori.preview"}}' "$net")" = "$owner"
        podman stop "$api" >/dev/null
        podman stop "$db" >/dev/null
        podman rm "$api" "$db" >/dev/null
        podman volume rm "$db-data" >/dev/null
        podman network rm "$net" >/dev/null
        podman secret rm "$name-admin" "$name-reader" >/dev/null
        echo "Removed disposable C3 smoke instance."
        exit;;
    stop) owned "$api"; owned "$db"
        if [ "$mode" = stage ]; then touch .stage-maintenance; fi
        podman stop "$api" && podman stop "$db"; exit;;
    start) owned "$api"; owned "$db"
        if [ "$mode" = stage ] && [ -e .stage-maintenance ]; then unlink .stage-maintenance; fi
        podman start "$db"
        for i in {1..45}; do
            if podman exec "$db" pg_isready -h 127.0.0.1 -U postgres -d dotori >/dev/null; then break; fi
            sleep 1
        done
        podman start "$api";;
    create)
        test -s ops-service.jar && test -s c3-ops.sql
        podman image exists "$pg" && podman image exists "$jre" || exit 2
        for resource in "$api" "$db"; do
            if podman container exists "$resource"; then echo "Already exists: $resource"; exit 2; fi
        done
        if podman network exists "$net" || podman volume exists "$db-data"; then echo 'Existing data, stop.'; exit 2; fi
        if [ "$mode" = smoke ]; then
            read -r OPS_JWT_PUBLIC_KEY
            read -r publisher
            [[ "$publisher" =~ ^[a-f0-9]{64}$ ]] || exit 2
        else
            OPS_JWT_PUBLIC_KEY="$(podman exec "${GUIDE_CONTAINER:?set running guide container}" printenv GUIDE_JWT_PUBLIC_KEY)"
        fi
        test -n "$OPS_JWT_PUBLIC_KEY"
        export OPS_JWT_PUBLIC_KEY
        reader="$(openssl rand -hex 32)"
        printf %s "$reader" | podman secret create "$name-reader" - >/dev/null
        openssl rand -hex 32 | podman secret create "$name-admin" - >/dev/null
        podman network create --internal --label "$label=$owner" "$net" >/dev/null
        podman volume create --label "$label=$owner" "$db-data" >/dev/null
        flags=(--pull=never --network "$net" --label "$label=$owner" --log-driver=k8s-file --log-opt max-size=2mb)
        ports=()
        if [ "$mode" = smoke ]; then ports=(-p 127.0.0.1::5432); fi
        podman run -d --name "$db" "${flags[@]}" "${ports[@]}" \
            --secret "$name-admin" -e "POSTGRES_PASSWORD_FILE=/run/secrets/$name-admin" \
            -e POSTGRES_DB=dotori -v "$db-data:/var/lib/postgresql/data" "$pg" >/dev/null
        for i in {1..45}; do
            if podman exec "$db" pg_isready -h 127.0.0.1 -U postgres -d dotori >/dev/null; then break; fi
            sleep 1
        done
        # Never put passwords on argv or in the repository.
        {
            printf '%s\n' 'CREATE ROLE dotori_guide NOLOGIN;' 'CREATE ROLE dotori_ops NOLOGIN;'
            echo 'CREATE ROLE dotori_c3_publisher NOLOGIN;'
            if [ "$mode" = smoke ]; then printf "ALTER ROLE dotori_c3_publisher LOGIN PASSWORD '%s';\n" "$publisher"; fi
            printf "CREATE ROLE dotori_ops_reader LOGIN PASSWORD '%s';\n" "$reader"
            printf '%s\n' 'REVOKE CREATE ON SCHEMA public FROM PUBLIC;' 'CREATE SCHEMA ops AUTHORIZATION dotori_ops;' 'SET ROLE dotori_ops;'
            cat c3-ops.sql
            echo 'GRANT USAGE ON SCHEMA ops TO dotori_c3_publisher;'
            echo 'GRANT SELECT ON ops.map_release TO dotori_c3_publisher;'
            echo 'GRANT EXECUTE ON FUNCTION ops.publish_korail(jsonb,integer,integer) TO dotori_c3_publisher;'
            printf '%s\n' 'GRANT USAGE ON SCHEMA ops TO dotori_ops_reader;' 'GRANT SELECT ON ops.application,ops.app_category,ops.map_release TO dotori_ops_reader;'
        } | psql_local
        unset reader publisher
        # Read-only web identity. The server never receives a publisher or signing credential.
        podman run -d --name "$api" "${flags[@]}" --user 10001:10001 \
            -v "$PWD/ops-service.jar:/app/ops-service.jar:ro,z" -p 127.0.0.1::8080 \
            --cap-drop=ALL --security-opt=no-new-privileges --read-only --tmpfs /tmp:rw,nosuid,nodev,size=96m \
            -e OPS_JWT_PUBLIC_KEY -e SPRING_DATASOURCE_USERNAME=dotori_ops_reader \
            --secret "$name-reader,type=env,target=SPRING_DATASOURCE_PASSWORD" \
            -e "SPRING_DATASOURCE_URL=jdbc:postgresql://$db:5432/dotori?currentSchema=ops" \
            -e SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=4 -e SPRING_DATASOURCE_HIKARI_CONNECTION_TIMEOUT=3000 \
            "$jre" java -Xmx256m -jar /app/ops-service.jar >/dev/null
        ;;
    *) exit 2;;
esac
for i in {1..65}; do
    if status 2>/dev/null; then exit 0; fi
    if ! podman inspect -f '{{.State.Running}}' "$api" | grep -q true; then break; fi
    sleep 1
done
echo 'Private preview unavailable' >&2
exit 1
