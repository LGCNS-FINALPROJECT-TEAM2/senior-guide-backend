-- Isolated C3 staging database. Requires the service roles from init-postgres.sh.
-- Run as the schema owner. Abort on any object collision; never replace existing data.
BEGIN;
CREATE TABLE ops.application (
    package varchar(200) PRIMARY KEY CHECK(package ~ '^[A-Za-z][A-Za-z0-9_.]*$'),
    name varchar(50) NOT NULL CHECK (length(name)>0),
    category varchar(32) CHECK (category IN ('COMMUNICATION','FOOD_AND_DRINK','TRAVEL_AND_LOCAL')),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE ops.app_category (
    package varchar(255) PRIMARY KEY,
    category varchar(32) CHECK (category IN ('COMMUNICATION','FOOD_AND_DRINK','TRAVEL_AND_LOCAL')),
    support varchar(16) NOT NULL CHECK (support IN ('SUPPORTED','LEARNING','EXCLUDED','BLOCKED')),
    reason varchar(200),
    classified_by varchar(16) NOT NULL DEFAULT 'MANUAL' CHECK (classified_by IN ('STORE_INFO','MANUAL')),
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by bigint,
    CHECK (CASE WHEN support IN ('BLOCKED','EXCLUDED') THEN length(btrim(coalesce(reason,'')))>0
                ELSE reason IS NULL END)
);
CREATE TABLE ops.map_release (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    package varchar(200) NOT NULL REFERENCES ops.application(package),
    map_version integer NOT NULL CHECK (map_version > 0),
    body jsonb NOT NULL,
    released_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    released_by bigint,
    restored_from integer CHECK (restored_from>0 AND restored_from<map_version),
    UNIQUE (package,map_version),
    CHECK (jsonb_typeof(body)='object' AND
           body ?& ARRAY['schema_version','package','map_version','app_version_range','screens','edges','features','category','published_at']
           AND (body->>'schema_version'='c3/0.4.0') IS TRUE AND (body->>'package'=package) IS TRUE
           AND (body->'map_version'=to_jsonb(map_version)) IS TRUE
           AND (jsonb_typeof(body->'screens')='array') IS TRUE AND (jsonb_typeof(body->'edges')='array') IS TRUE)
);
CREATE INDEX map_release_released_at_idx ON ops.map_release(released_at);
-- A disabled app or a missing release must not claim to be supported.
-- The guide only needs the decision, never the full application table.
CREATE VIEW ops.app_support AS
SELECT c.package, c.category,
  CASE WHEN c.support IN ('EXCLUDED','BLOCKED') THEN c.support
       WHEN a.enabled AND EXISTS (
           SELECT FROM ops.map_release m WHERE m.package=c.package
       ) THEN 'SUPPORTED'
       ELSE 'LEARNING' END AS support,
  c.reason
FROM ops.app_category c LEFT JOIN ops.application a USING(package);
REVOKE ALL ON ops.app_support FROM PUBLIC;
REVOKE ALL ON ops.application,ops.app_category,ops.map_release FROM PUBLIC;
GRANT USAGE ON SCHEMA ops TO dotori_guide;
-- A2 (12/22): the guide reads the decision, not the underlying category or application.
GRANT SELECT ON ops.app_support,ops.map_release TO dotori_guide;
-- Only the reviewed, offline operator can execute this entry point. No web DML.
-- The caller must validate the JSON schema, semantics, privacy and route first.
CREATE FUNCTION ops.publish_korail(doc jsonb, expected integer, restore integer)
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp AS $$
DECLARE
    pkg constant text := 'com.korail.talk';
    head integer;
    active boolean;
    policy text;
    cat text;
    stamp timestamptz := date_trunc('second',clock_timestamp());
    saved jsonb;
BEGIN
    IF doc->>'package' IS DISTINCT FROM pkg OR
       doc->>'category' IS DISTINCT FROM 'TRAVEL_AND_LOCAL' THEN
        RAISE EXCEPTION 'WRONG_TARGET';
    END IF;
    INSERT INTO ops.application(package,name,category) VALUES(pkg,'코레일톡',doc->>'category')
        ON CONFLICT DO NOTHING;
    SELECT enabled INTO STRICT active FROM ops.application WHERE package=pkg FOR UPDATE;
    IF NOT active THEN RAISE EXCEPTION 'APP_DISABLED'; END IF;
    INSERT INTO ops.app_category(package,category,support,classified_by)
        VALUES(pkg,doc->>'category','LEARNING','MANUAL') ON CONFLICT DO NOTHING;
    SELECT support,category INTO STRICT policy,cat FROM ops.app_category WHERE package=pkg FOR UPDATE;
    IF policy IN ('BLOCKED','EXCLUDED') OR cat IS DISTINCT FROM doc->>'category' THEN
        RAISE EXCEPTION 'SUPPORT_POLICY';
    END IF;
    SELECT coalesce(max(map_version),0) INTO head FROM ops.map_release WHERE package=pkg;
    IF head IS DISTINCT FROM expected THEN RAISE EXCEPTION 'STALE_HEAD'; END IF;
    IF restore IS NOT NULL AND (restore>=head OR NOT EXISTS (
        SELECT FROM ops.map_release WHERE package=pkg AND map_version=restore AND body=doc
    )) THEN RAISE EXCEPTION 'RESTORE_SOURCE'; END IF;
    doc := doc || jsonb_build_object('map_version',head+1,'published_at',stamp);
    INSERT INTO ops.map_release(package,map_version,body,released_at,restored_from)
        VALUES(pkg,head+1,doc,stamp,restore) RETURNING body INTO saved;
    IF saved IS DISTINCT FROM doc THEN RAISE EXCEPTION 'READ_BACK'; END IF;
    RETURN head+1;
END $$;
REVOKE ALL ON FUNCTION ops.publish_korail(jsonb,integer,integer) FROM PUBLIC;
COMMIT;
