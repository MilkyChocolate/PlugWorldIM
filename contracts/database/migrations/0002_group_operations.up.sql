-- Immutable replay inputs/results are written by the group business transaction.
CREATE TABLE public.group_operation_receipts (
    actor_id uuid NOT NULL REFERENCES public.users(user_id),
    operation text NOT NULL CHECK (operation IN ('CREATE', 'ADD')),
    request_id uuid NOT NULL,
    conversation_id uuid NOT NULL REFERENCES public.conversations(conversation_id),
    target_user_ids uuid[] NOT NULL,
    added_member_user_ids uuid[] NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (actor_id, operation, conversation_id, request_id),
    CHECK (cardinality(target_user_ids) > 0
        AND array_ndims(target_user_ids) = 1 AND array_lower(target_user_ids, 1) = 1
        AND array_position(target_user_ids, NULL) IS NULL),
    CHECK ((cardinality(added_member_user_ids) = 0 OR
            (array_ndims(added_member_user_ids) = 1 AND array_lower(added_member_user_ids, 1) = 1))
        AND array_position(added_member_user_ids, NULL) IS NULL),
    CHECK (NOT actor_id = ANY(target_user_ids)),
    CHECK ((operation = 'ADD' AND added_member_user_ids <@ target_user_ids)
        OR (operation = 'CREATE' AND added_member_user_ids @> target_user_ids
            AND added_member_user_ids @> ARRAY[actor_id]
            AND cardinality(added_member_user_ids) = cardinality(target_user_ids) + 1))
);
CREATE UNIQUE INDEX group_create_receipt_identity ON public.group_operation_receipts(actor_id, request_id)
    WHERE operation = 'CREATE';
