-- A conversation cannot be repurposed for another listing or person, even before its first message.
-- Same-value upserts and activity/read-state updates remain valid.
CREATE FUNCTION public.keep_conversation_membership() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path = '' AS $$
BEGIN
    IF (NEW.listing_id, NEW.buyer_id, NEW.seller_id)
        IS DISTINCT FROM (OLD.listing_id, OLD.buyer_id, OLD.seller_id) THEN
        RAISE EXCEPTION 'Conversation membership is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION public.keep_conversation_membership() FROM PUBLIC;
CREATE TRIGGER conversations_keep_membership
    BEFORE UPDATE OF listing_id, buyer_id, seller_id ON public.conversations
    FOR EACH ROW EXECUTE FUNCTION public.keep_conversation_membership();
