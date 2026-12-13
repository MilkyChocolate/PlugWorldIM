-- Reviewed template executed only by provision_roles.py, inside its transaction.
-- Identifiers are validated/quoted by that administrator entry point.
DO $pwim_roles$
DECLARE allowed oid[];
BEGIN
 IF current_setting('server_version_num')::integer / 10000 <> 16 THEN
   RAISE EXCEPTION 'PostgreSQL 16 is required';
 END IF;
 IF (SELECT nspowner FROM pg_namespace WHERE nspname='public') IN
    (SELECT oid FROM pg_roles WHERE rolname IN ({{migrator_literal}},{{core_literal}},{{gateway_literal}})) THEN
   RAISE EXCEPTION 'public schema must retain its administrative owner';
 END IF;
 SELECT array_agg(oid) INTO allowed FROM pg_roles WHERE rolname IN
   ({{migrator_literal}},{{core_literal}},{{gateway_literal}},current_user,'pg_database_owner');
 allowed := allowed || 0::oid;
 IF EXISTS(SELECT 1 FROM pg_namespace n CROSS JOIN LATERAL aclexplode(n.nspacl) a
     WHERE n.nspname IN ('public','pwim_migration') AND NOT a.grantee=ANY(allowed)) OR
    EXISTS(SELECT 1 FROM pg_database d CROSS JOIN LATERAL aclexplode(d.datacl) a
     WHERE d.datname=current_database() AND NOT a.grantee=ANY(allowed)) OR
    EXISTS(SELECT 1 FROM pg_default_acl d CROSS JOIN LATERAL aclexplode(d.defaclacl) a
     WHERE d.defaclrole=(SELECT oid FROM pg_roles WHERE rolname={{migrator_literal}}) AND NOT a.grantee=ANY(allowed)) THEN
   RAISE EXCEPTION 'unrelated schema, database or default grantee';
 END IF;
END $pwim_roles$;
REVOKE ALL ON DATABASE {{database}} FROM PUBLIC, {{migrator}}, {{core}}, {{gateway}};
GRANT CONNECT, CREATE ON DATABASE {{database}} TO {{migrator}};
GRANT CONNECT ON DATABASE {{database}} TO {{core}}, {{gateway}};
REVOKE ALL ON SCHEMA public FROM PUBLIC, {{migrator}}, {{core}}, {{gateway}};
GRANT USAGE, CREATE ON SCHEMA public TO {{migrator}};
GRANT USAGE ON SCHEMA public TO {{core}}, {{gateway}};
-- No automatic DML/SELECT for future objects. New migrations need reviewed grants.
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} REVOKE ALL ON TABLES FROM PUBLIC, {{core}}, {{gateway}};
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} REVOKE ALL ON SEQUENCES FROM PUBLIC, {{core}}, {{gateway}};
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} REVOKE ALL ON FUNCTIONS FROM PUBLIC, {{core}}, {{gateway}};
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} REVOKE ALL ON SCHEMAS FROM PUBLIC, {{core}}, {{gateway}};
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} IN SCHEMA public REVOKE ALL ON TABLES FROM PUBLIC, {{core}}, {{gateway}};
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} IN SCHEMA public REVOKE ALL ON SEQUENCES FROM PUBLIC, {{core}}, {{gateway}};
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} IN SCHEMA public REVOKE ALL ON FUNCTIONS FROM PUBLIC, {{core}}, {{gateway}};
-- AFTER_MIGRATION
DO $pwim_roles$
DECLARE owner_id oid; item record; allowed oid[];
BEGIN
 SELECT oid INTO owner_id FROM pg_roles WHERE rolname={{migrator_literal}};
 SELECT array_agg(oid) INTO allowed FROM pg_roles
   WHERE rolname IN ({{migrator_literal}},{{core_literal}},{{gateway_literal}},current_user);
 allowed := allowed || 0::oid;
 IF EXISTS(SELECT 1 FROM pg_namespace WHERE nspname NOT IN ('public','pwim_migration','information_schema') AND nspname !~ '^pg_') OR
    NOT EXISTS(SELECT 1 FROM pg_namespace WHERE nspname='pwim_migration' AND nspowner=owner_id) OR
    EXISTS(SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN ('public','pwim_migration')) THEN
   RAISE EXCEPTION 'unexpected schema or callable objects';
 END IF;
 IF (SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
       WHERE n.nspname='public' AND c.relkind='r') <> 9 OR
    EXISTS(SELECT 1 FROM unnest(ARRAY['users','sessions','conversations','friendships','conversation_members',
       'messages','outbox_events','user_sync_events','group_operation_receipts']) AS t(name)
       LEFT JOIN pg_class c ON c.oid=to_regclass('public.' || t.name) WHERE c.oid IS NULL OR c.relkind<>'r') OR
    NOT EXISTS(SELECT 1 FROM pg_class WHERE oid=to_regclass('pwim_migration.history') AND relkind='r') OR
    EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
       WHERE n.nspname IN ('public','pwim_migration') AND (c.relowner<>owner_id OR c.relkind NOT IN ('r','i','S'))) THEN
   RAISE EXCEPTION 'migration-owned formal schema is required; no ownership adoption';
 END IF;
 IF EXISTS(SELECT 1 FROM pg_default_acl d CROSS JOIN LATERAL aclexplode(d.defaclacl) a
     WHERE d.defaclrole=owner_id AND NOT a.grantee=ANY(allowed)) OR
    EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace CROSS JOIN LATERAL aclexplode(c.relacl) a
     WHERE n.nspname IN ('public','pwim_migration') AND NOT a.grantee=ANY(allowed)) OR
    EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace JOIN pg_attribute t ON t.attrelid=c.oid
     CROSS JOIN LATERAL aclexplode(t.attacl) a WHERE n.nspname IN ('public','pwim_migration') AND NOT a.grantee=ANY(allowed)) THEN
   RAISE EXCEPTION 'unrelated grantees require manual administrative review';
 END IF;
 -- Table revocation alone does not remove previously granted column privileges.
 FOR item IN SELECT n.nspname,c.relname,a.attname FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
   JOIN pg_attribute a ON a.attrelid=c.oid WHERE n.nspname IN ('public','pwim_migration') AND c.relkind='r'
   AND a.attnum>0 AND NOT a.attisdropped LOOP
   EXECUTE format('REVOKE ALL (%I) ON TABLE %I.%I FROM PUBLIC, %I, %I',item.attname,item.nspname,item.relname,{{core_literal}},{{gateway_literal}});
 END LOOP;
END $pwim_roles$;
REVOKE ALL ON ALL TABLES IN SCHEMA public, pwim_migration FROM PUBLIC, {{core}}, {{gateway}};
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public, pwim_migration FROM PUBLIC, {{core}}, {{gateway}};
REVOKE ALL ON SCHEMA pwim_migration FROM PUBLIC, {{core}}, {{gateway}};
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} IN SCHEMA pwim_migration REVOKE ALL ON TABLES FROM PUBLIC, {{core}}, {{gateway}};
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} IN SCHEMA pwim_migration REVOKE ALL ON SEQUENCES FROM PUBLIC, {{core}}, {{gateway}};
ALTER DEFAULT PRIVILEGES FOR ROLE {{migrator}} IN SCHEMA pwim_migration REVOKE ALL ON FUNCTIONS FROM PUBLIC, {{core}}, {{gateway}};
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE
 public.users, public.sessions, public.conversations, public.friendships,
 public.conversation_members, public.messages, public.outbox_events,
 public.user_sync_events, public.group_operation_receipts TO {{core}};
-- USAGE permits nextval/currval, not setval/ALTER SEQUENCE.
GRANT USAGE ON SEQUENCE public.user_sync_events_cursor_id_seq TO {{core}};
GRANT SELECT (user_id,client_type,session_id,session_epoch,status,expires_at)
 ON TABLE public.sessions TO {{gateway}};
GRANT SELECT (user_id,event_type,payload,cursor_id)
 ON TABLE public.user_sync_events TO {{gateway}};
