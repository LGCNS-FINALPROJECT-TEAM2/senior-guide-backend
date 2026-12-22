-- Isolated C3 staging database. Requires the service roles from init-postgres.sh.
-- Run as the schema owner. Abort on any object collision; never replace existing data.
BEGIN;
CREATE TABLE ops.application (
    package varchar(255) PRIMARY KEY,
    name varchar(50) NOT NULL CHECK (length(name)>0),
    enabled boolean NOT NULL DEFAULT true
);
CREATE TABLE ops.app_category (
    package varchar(255) PRIMARY KEY,
    category text CHECK (category IN ('COMMUNICATION','FOOD_AND_DRINK','TRAVEL_AND_LOCAL')),
    support text NOT NULL CHECK (support IN ('SUPPORTED','LEARNING','EXCLUDED','BLOCKED')),
    reason varchar(200),
    CHECK (CASE WHEN support IN ('BLOCKED','EXCLUDED') THEN length(btrim(coalesce(reason,'')))>0
                ELSE reason IS NULL END),
    CHECK (support <> 'SUPPORTED' OR category IS NOT NULL)
);
CREATE TABLE ops.map_release (
    package varchar(255) NOT NULL REFERENCES ops.application(package),
    map_version integer NOT NULL CHECK (map_version > 0),
    body jsonb NOT NULL,
    released_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (package,map_version),
    CHECK (jsonb_typeof(body)='object' AND
           body ?& ARRAY['schema_version','package','map_version','app_version_range','screens','edges','features','category','published_at']
           AND (body->>'schema_version'='c3/0.4.0') IS TRUE AND (body->>'package'=package) IS TRUE
           AND (body->'map_version'=to_jsonb(map_version)) IS TRUE
           AND (jsonb_typeof(body->'screens')='array') IS TRUE AND (jsonb_typeof(body->'edges')='array') IS TRUE)
);
-- A disabled app or a missing release must not claim to be supported.
-- The guide only needs the decision, never the full application table.
CREATE VIEW ops.app_support AS
SELECT c.package, c.category,
  CASE WHEN c.support IN ('EXCLUDED','BLOCKED') THEN c.support
       WHEN c.support='SUPPORTED' AND a.enabled AND EXISTS (
           SELECT FROM ops.map_release m WHERE m.package=c.package
       ) THEN 'SUPPORTED'
       ELSE 'LEARNING' END AS support,
  c.reason
FROM ops.app_category c LEFT JOIN ops.application a USING(package);
REVOKE ALL ON ops.app_support FROM PUBLIC;
GRANT SELECT ON ops.app_support TO dotori_guide;
REVOKE ALL ON ops.application,ops.app_category,ops.map_release FROM PUBLIC;
GRANT USAGE ON SCHEMA ops TO dotori_guide;
GRANT SELECT ON ops.app_category,ops.map_release TO dotori_guide;
COMMIT;
