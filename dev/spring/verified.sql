-- Optional read policy, applied once by the ops schema owner after c3-ops.sql.
-- Apply the separate 0.5.0 publication migration before publishing new maps.
-- Approval covers the validated release's entire advertised version range.
-- Insert an approval after review. Set revoked_at to withdraw it from reads.
-- Enable dotori.maps.verified-only only after the views and approvals are ready.
BEGIN;

CREATE TABLE ops.map_release_approval (
    package varchar(200) NOT NULL,
    map_version integer NOT NULL,
    revoked_at timestamptz,
    PRIMARY KEY (package, map_version),
    FOREIGN KEY (package, map_version) REFERENCES ops.map_release (package, map_version)
);

CREATE VIEW ops.verified_map_release AS
SELECT r.package, r.map_version, r.body
FROM ops.map_release r JOIN ops.map_release_approval a USING (package, map_version)
WHERE a.revoked_at IS NULL
  AND r.body->>'schema_version' = 'c3/0.5.0'
  AND jsonb_typeof(r.body #> '{app_version_range,from}') = 'string'
  AND jsonb_typeof(r.body #> '{app_version_range,to}') = 'string'
  AND btrim(r.body #>> '{app_version_range,from}') <> ''
  AND btrim(r.body #>> '{app_version_range,to}') <> '';

REVOKE ALL ON ops.map_release_approval, ops.verified_map_release FROM PUBLIC;
DO $grants$
BEGIN
    IF to_regrole('dotori_ops_reader') IS NOT NULL THEN
        GRANT SELECT ON ops.verified_map_release TO dotori_ops_reader;
    END IF;
END $grants$;

COMMIT;
