-- Existing C3 schema at backend 24169f5. Run with ON_ERROR_STOP enabled.
-- Execute as dotori_ops or an administrator allowed to SET ROLE dotori_ops.
BEGIN;
SET LOCAL lock_timeout = '2s';
SET LOCAL statement_timeout = '10s';
SET LOCAL ROLE dotori_ops;

DO $preflight$
BEGIN
    IF NOT EXISTS (
        SELECT FROM pg_catalog.pg_class
        WHERE oid = 'ops.app_support'::regclass AND relkind = 'v'
          AND relowner = 'dotori_ops'::regrole
          AND NOT coalesce(reloptions @> ARRAY['security_invoker=true'], false)
    ) THEN
        RAISE EXCEPTION 'Expected operator-owned support view with owner permissions';
    END IF;
    IF EXISTS (
        SELECT FROM pg_catalog.pg_roles
        WHERE rolname = 'dotori_guide' AND
              (rolsuper OR rolcreatedb OR rolcreaterole OR rolbypassrls OR rolreplication)
    ) OR pg_has_role('dotori_guide','dotori_ops','MEMBER')
      OR EXISTS (
          SELECT FROM pg_catalog.pg_roles
          WHERE rolname IN ('dotori_ops_reader', 'dotori_c3_publisher')
            AND pg_has_role('dotori_guide',oid,'MEMBER')
      )
      OR has_schema_privilege('dotori_guide','ops','CREATE')
      OR NOT has_schema_privilege('dotori_guide','ops','USAGE') THEN
        RAISE EXCEPTION 'Unexpected guide role privileges or schema access';
    END IF;
    IF NOT has_table_privilege('dotori_guide','ops.app_support','SELECT')
       OR NOT has_table_privilege('dotori_guide','ops.map_release','SELECT')
       OR has_table_privilege('dotori_guide','ops.app_support','SELECT WITH GRANT OPTION')
       OR has_table_privilege('dotori_guide','ops.map_release','SELECT WITH GRANT OPTION') THEN
        RAISE EXCEPTION 'Expected read-only access to support view and published maps';
    END IF;
END $preflight$;

REVOKE SELECT ON ops.app_category FROM dotori_guide RESTRICT;

DO $postflight$
DECLARE target regclass;
BEGIN
    IF has_any_column_privilege('dotori_guide','ops.app_category','SELECT')
       OR has_any_column_privilege('dotori_guide','ops.application','SELECT') THEN
        RAISE EXCEPTION 'Unexpected direct read remains through ownership, role, PUBLIC or column grant';
    END IF;
    FOREACH target IN ARRAY ARRAY['ops.application'::regclass, 'ops.app_category'::regclass,
                                   'ops.map_release'::regclass, 'ops.app_support'::regclass] LOOP
        IF has_any_column_privilege('dotori_guide',target,'INSERT, UPDATE, REFERENCES')
           OR has_table_privilege('dotori_guide',target,'DELETE, TRUNCATE, TRIGGER') THEN
            RAISE EXCEPTION 'Unexpected guide write access on %', target;
        END IF;
    END LOOP;
    IF has_function_privilege('dotori_guide','ops.publish_korail(jsonb,integer,integer)','EXECUTE') THEN
        RAISE EXCEPTION 'Unexpected guide access to publish function';
    END IF;
END $postflight$;
COMMIT;
