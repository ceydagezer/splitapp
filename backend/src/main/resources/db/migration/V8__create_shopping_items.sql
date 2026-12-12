-- The group's shared shopping list. One list per group; items are grouped by category in the app.

CREATE TABLE shopping_items (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id         BIGINT        NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    name             VARCHAR(100)  NOT NULL,
    -- Free text: "2 kg", "1 paket", "6".
    quantity         VARCHAR(30),
    note             VARCHAR(200),
    category         VARCHAR(20)   NOT NULL,
    -- NEEDED (on the list) or BOUGHT.
    status           VARCHAR(10)   NOT NULL,
    added_by_member  BIGINT        NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    added_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    bought_by_member BIGINT        REFERENCES group_members (id) ON DELETE CASCADE,
    bought_at        TIMESTAMPTZ,
    -- The expense this purchase was recorded in ("checkout"). Deleting the expense keeps the item as bought.
    expense_id       BIGINT        REFERENCES expenses (id) ON DELETE SET NULL,
    CONSTRAINT shopping_items_bought_check CHECK ((status = 'BOUGHT') = (bought_by_member IS NOT NULL AND bought_at IS NOT NULL))
);

CREATE INDEX shopping_items_group_status_idx ON shopping_items (group_id, status);

-- "Süt" can't be on the list twice: two people adding milk at the same moment end up with one row.
-- Case-insensitive (lower), and only for items still needed; the bought history may repeat freely.
CREATE UNIQUE INDEX shopping_items_needed_name_key ON shopping_items (group_id, lower(name)) WHERE status = 'NEEDED';
