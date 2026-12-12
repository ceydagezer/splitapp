-- Recurring bills: rent, internet, subscriptions... set up once, turned into a normal expense on every due date.

CREATE TABLE recurring_bills (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id             BIGINT        NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    -- The expense every occurrence becomes (same meaning as the columns in `expenses`).
    description          VARCHAR(100)  NOT NULL,
    amount               BIGINT        NOT NULL CHECK (amount > 0),
    currency             VARCHAR(3)    NOT NULL,
    category             VARCHAR(20)   NOT NULL,
    split_type           VARCHAR(10)   NOT NULL,
    note                 VARCHAR(500),
    -- The schedule. Occurrence n is due on start_date + n weeks/months/years, always counted from
    -- start_date (never from the previous due date), so a bill started on the 31st returns to the 31st
    -- after February instead of drifting to the 28th forever.
    frequency            VARCHAR(10)   NOT NULL,
    start_date           DATE          NOT NULL,
    end_date             DATE,
    -- Whose "today" decides that a bill is due (the creator's time zone, e.g. Europe/Istanbul).
    time_zone            VARCHAR(50)   NOT NULL,
    -- How many occurrences have been turned into expenses = the number of the next one.
    occurrences_created  INTEGER       NOT NULL DEFAULT 0,
    -- When the next occurrence is due. NULL = the bill has ended.
    next_due_on          DATE,
    -- NULL = running. BY_USER = paused by hand. MEMBER_LEFT = someone on the bill is no longer in the group.
    paused_reason        VARCHAR(20),
    created_by_member    BIGINT        NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT recurring_bills_dates_check CHECK (end_date IS NULL OR end_date >= start_date)
);

CREATE INDEX recurring_bills_group_idx ON recurring_bills (group_id);
-- The scheduler asks "which running bills are due?" every hour; this index covers exactly that.
CREATE INDEX recurring_bills_due_idx ON recurring_bills (next_due_on) WHERE paused_reason IS NULL;

-- Who pays and who shares, already worked out (same columns as expense_parts). Copied into
-- expense_parts on every occurrence; the amount is fixed, so the result is the same each time.
CREATE TABLE recurring_bill_parts (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    bill_id      BIGINT  NOT NULL REFERENCES recurring_bills (id) ON DELETE CASCADE,
    member_id    BIGINT  NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    paid         BIGINT  NOT NULL DEFAULT 0 CHECK (paid >= 0),
    owed         BIGINT  NOT NULL DEFAULT 0 CHECK (owed >= 0),
    split_value  BIGINT,
    CONSTRAINT recurring_bill_parts_bill_member_key UNIQUE (bill_id, member_id)
);

-- Expenses remember which bill (and which occurrence of it) created them. Deleting the bill keeps
-- the expenses that already happened; they just stop pointing at it.
ALTER TABLE expenses
    ADD COLUMN recurring_bill_id BIGINT REFERENCES recurring_bills (id) ON DELETE SET NULL,
    ADD COLUMN bill_occurrence   INTEGER;

-- The safety net against double billing: even if two servers (or a retry after a crash) try to create
-- the same occurrence at the same time, the database accepts only one. NULLs never collide, so
-- hand-made expenses are not affected.
ALTER TABLE expenses
    ADD CONSTRAINT expenses_bill_occurrence_key UNIQUE (recurring_bill_id, bill_occurrence);
