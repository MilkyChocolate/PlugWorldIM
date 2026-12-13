-- PostgreSQL 16 IM schema. Apply only through the reviewed migration runner.
CREATE TABLE public.users (
    user_id uuid PRIMARY KEY,
    username text NOT NULL UNIQUE CHECK (length(username) > 0),
    display_name text NOT NULL,
    password_hash text NOT NULL CHECK (length(password_hash) > 0),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE public.sessions (
    user_id uuid NOT NULL REFERENCES public.users(user_id),
    client_type text NOT NULL CHECK (client_type = 'DESKTOP'),
    session_id uuid NOT NULL UNIQUE,
    session_epoch bigint NOT NULL CHECK (session_epoch > 0),
    refresh_token_hash text UNIQUE,
    status text NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED')),
    device_id text NOT NULL,
    expires_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, client_type),
    CHECK (status <> 'ACTIVE' OR (refresh_token_hash IS NOT NULL AND length(refresh_token_hash) > 0))
);

CREATE TABLE public.conversations (
    conversation_id uuid PRIMARY KEY,
    kind text NOT NULL CHECK (kind IN ('DIRECT', 'GROUP')),
    direct_user_low_id uuid REFERENCES public.users(user_id),
    direct_user_high_id uuid REFERENCES public.users(user_id),
    next_seq bigint NOT NULL DEFAULT 1 CHECK (next_seq > 0),
    created_by uuid NOT NULL REFERENCES public.users(user_id),
    group_create_request_id uuid,
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (conversation_id, direct_user_low_id, direct_user_high_id),
    UNIQUE (direct_user_low_id, direct_user_high_id),
    UNIQUE (created_by, group_create_request_id),
    CHECK ((kind = 'DIRECT' AND direct_user_low_id IS NOT NULL AND direct_user_high_id IS NOT NULL
            AND direct_user_low_id < direct_user_high_id AND group_create_request_id IS NULL)
        OR (kind = 'GROUP' AND direct_user_low_id IS NULL AND direct_user_high_id IS NULL
            AND group_create_request_id IS NOT NULL))
);

CREATE TABLE public.friendships (
    user_low_id uuid NOT NULL REFERENCES public.users(user_id),
    user_high_id uuid NOT NULL REFERENCES public.users(user_id),
    direct_conversation_id uuid NOT NULL UNIQUE,
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_low_id, user_high_id),
    CHECK (user_low_id < user_high_id),
    FOREIGN KEY (direct_conversation_id, user_low_id, user_high_id)
        REFERENCES public.conversations(conversation_id, direct_user_low_id, direct_user_high_id)
);

CREATE TABLE public.conversation_members (
    conversation_id uuid NOT NULL REFERENCES public.conversations(conversation_id),
    user_id uuid NOT NULL REFERENCES public.users(user_id),
    role text NOT NULL CHECK (role IN ('OWNER', 'MEMBER')),
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    joined_at timestamptz NOT NULL DEFAULT now(),
    left_at timestamptz,
    PRIMARY KEY (conversation_id, user_id),
    CHECK (left_at IS NULL OR left_at >= joined_at)
);
CREATE INDEX conversation_members_active_user ON public.conversation_members(user_id, conversation_id)
    WHERE left_at IS NULL;

CREATE TABLE public.messages (
    server_message_id uuid PRIMARY KEY,
    conversation_id uuid NOT NULL REFERENCES public.conversations(conversation_id),
    sender_id uuid NOT NULL REFERENCES public.users(user_id),
    request_id uuid NOT NULL,
    seq bigint NOT NULL CHECK (seq > 0),
    kind text NOT NULL CHECK (kind = 'TEXT'),
    text_body text NOT NULL CHECK (char_length(text_body) BETWEEN 1 AND 4096),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (conversation_id, request_id),
    UNIQUE (conversation_id, seq),
    UNIQUE (server_message_id, conversation_id)
);

CREATE TABLE public.outbox_events (
    event_id uuid PRIMARY KEY,
    aggregate_type text NOT NULL CHECK (length(aggregate_type) > 0),
    aggregate_id uuid NOT NULL,
    event_type text NOT NULL CHECK (event_type IN
        ('message.created', 'session.revoked')),
    conversation_id uuid REFERENCES public.conversations(conversation_id),
    message_id uuid,
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    published_at timestamptz,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    FOREIGN KEY (message_id, conversation_id) REFERENCES public.messages(server_message_id, conversation_id),
    CHECK (((event_type = 'message.created' AND message_id IS NOT NULL AND conversation_id IS NOT NULL
               AND aggregate_type = 'message' AND aggregate_id = message_id)
        OR (event_type <> 'message.created' AND message_id IS NULL)) IS TRUE),
    CHECK ((event_type <> 'session.revoked' OR
        (aggregate_type = 'session' AND message_id IS NULL AND conversation_id IS NULL
         AND payload->>'reason' IN ('LOGOUT', 'REPLACED', 'REVOKED')
         AND payload = jsonb_build_object('sessionId', aggregate_id::text, 'reason', payload->>'reason'))) IS TRUE)
);
CREATE UNIQUE INDEX outbox_one_message_created ON public.outbox_events(message_id)
    WHERE event_type = 'message.created';
CREATE INDEX outbox_unpublished ON public.outbox_events(created_at, event_id)
    WHERE published_at IS NULL;

CREATE TABLE public.user_sync_events (
    user_id uuid NOT NULL REFERENCES public.users(user_id),
    cursor_id bigint GENERATED ALWAYS AS IDENTITY CHECK (cursor_id > 0),
    event_type text NOT NULL CHECK (event_type IN
        ('friend.changed', 'conversation.changed', 'membership.changed', 'session.revoked')),
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, cursor_id),
    CHECK ((event_type <> 'session.revoked' OR
        (payload->>'sessionId' ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
         AND payload->>'reason' IN ('LOGOUT', 'REPLACED', 'REVOKED')
         AND payload = jsonb_build_object('sessionId', payload->>'sessionId', 'reason', payload->>'reason'))) IS TRUE),
    CHECK ((event_type = 'session.revoked' OR
        (payload->>'kind' = event_type
         AND payload->>'eventId' ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
         AND payload->>'subjectId' ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
         AND jsonb_typeof(payload->'revision') = 'number'
         AND payload->>'revision' ~ '^[1-9][0-9]*$'
         AND (payload->>'revision')::numeric <= 9223372036854775807)) IS TRUE)
);
