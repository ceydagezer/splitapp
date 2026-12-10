-- Shared expenses, who paid and who owes what, and payments between members.
--
-- All money columns are BIGINT in the currency's minor unit (kuruş for TRY): 125.50 TL is stored as 12550.
-- Never floating point: 0.1 + 0.2 is not exactly 0.3 in binary, and money must add up to the last kuruş.
-- Balances are not stored anywhere; they are always summed from these rows, so they can't drift out of sync.

CREATE TABLE expenses (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id           BIGINT        NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    description        VARCHAR(100)  NOT NULL,
    amount             BIGINT        NOT NULL CHECK (amount > 0),
    -- Copied from the group when the expense is created.
    currency           VARCHAR(3)    NOT NULL,
    category           VARCHAR(20)   NOT NULL,
    split_type         VARCHAR(10)   NOT NULL,
    -- The day the money was spent (chosen by the user), not when the row was created.
    spent_on           DATE          NOT NULL,
    note               VARCHAR(500),
    -- Membership rows are never deleted while the group exists, so this always points somewhere.
    created_by_member  BIGINT        NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- The expense list is read newest first, page by page.
CREATE INDEX expenses_group_date_idx ON expenses (group_id, spent_on DESC, id DESC);

-- One row per person involved in an expense. `paid` is what they put in, `owed` is their share.
-- Sum of paid = sum of owed = expenses.amount (checked by ExpenseService before saving).
-- One row can be both: "I paid 300 and my share is 100".
CREATE TABLE expense_parts (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    expense_id   BIGINT  NOT NULL REFERENCES expenses (id) ON DELETE CASCADE,
    member_id    BIGINT  NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    paid         BIGINT  NOT NULL DEFAULT 0 CHECK (paid >= 0),
    owed         BIGINT  NOT NULL DEFAULT 0 CHECK (owed >= 0),
    -- What the user typed for this person, so the edit screen can show it again:
    -- percentage in basis points (12.5% = 1250), a share count, an exact amount, or 1 for EQUAL.
    -- NULL = this person only paid and is not part of the split.
    split_value  BIGINT,
    CONSTRAINT expense_parts_expense_member_key UNIQUE (expense_id, member_id)
);

CREATE INDEX expense_parts_member_idx ON expense_parts (member_id);

-- "Ali paid Ayşe 150 TL" — money moving between two members to settle debts.
CREATE TABLE settlements (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id           BIGINT        NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    from_member        BIGINT        NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    to_member          BIGINT        NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    amount             BIGINT        NOT NULL CHECK (amount > 0),
    currency           VARCHAR(3)    NOT NULL,
    paid_on            DATE          NOT NULL,
    note               VARCHAR(200),
    created_by_member  BIGINT        NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT settlements_two_people_check CHECK (from_member <> to_member)
);

CREATE INDEX settlements_group_date_idx ON settlements (group_id, paid_on DESC, id DESC);
