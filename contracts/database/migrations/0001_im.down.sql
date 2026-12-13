-- All IM tables must be empty; the runner locks and verifies them first.
DROP TABLE public.user_sync_events;
DROP TABLE public.outbox_events;
DROP TABLE public.messages;
DROP TABLE public.conversation_members;
DROP TABLE public.friendships;
DROP TABLE public.conversations;
DROP TABLE public.sessions;
DROP TABLE public.users;
