-- Household tasks ("fix the curtain rod") and recurring chores that rotate between members
-- ("take out the trash every Monday: Ceyda, then Ali, then Ayşe").

-- A chore is a template: the hourly run turns each due occurrence into a task for whoever's turn it is.
CREATE TABLE chores (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id             BIGINT        NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    title                VARCHAR(100)  NOT NULL,
    note                 VARCHAR(500),
    frequency            VARCHAR(10)   NOT NULL,
    -- Occurrence n is due on start_date + n days/weeks/months (counted from the start, like bills).
    start_date           DATE          NOT NULL,
    time_zone            VARCHAR(50)   NOT NULL,
    occurrences_created  INTEGER       NOT NULL DEFAULT 0,
    next_due_on          DATE          NOT NULL,
    -- Position in chore_rotation of the person whose turn is next.
    next_turn            INTEGER       NOT NULL DEFAULT 0,
    paused               BOOLEAN       NOT NULL DEFAULT FALSE,
    created_by_member    BIGINT        NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE INDEX chores_group_idx ON chores (group_id);
CREATE INDEX chores_due_idx ON chores (next_due_on) WHERE NOT paused;

-- The order in which members take turns. position 0, 1, 2... with no gaps.
CREATE TABLE chore_rotation (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    chore_id   BIGINT   NOT NULL REFERENCES chores (id) ON DELETE CASCADE,
    position   INTEGER  NOT NULL CHECK (position >= 0),
    member_id  BIGINT   NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    CONSTRAINT chore_rotation_position_key UNIQUE (chore_id, position),
    CONSTRAINT chore_rotation_member_key UNIQUE (chore_id, member_id)
);

-- One thing to do. Made by hand, or by a chore (chore_id + chore_occurrence set).
CREATE TABLE tasks (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    group_id             BIGINT        NOT NULL REFERENCES groups (id) ON DELETE CASCADE,
    title                VARCHAR(100)  NOT NULL,
    note                 VARCHAR(500),
    -- NULL = anyone can do it.
    assignee_member      BIGINT        REFERENCES group_members (id) ON DELETE CASCADE,
    due_on               DATE,
    -- OPEN, DONE, or MISSED (a chore task nobody did before the next one was due).
    status               VARCHAR(10)   NOT NULL,
    completed_by_member  BIGINT        REFERENCES group_members (id) ON DELETE CASCADE,
    completed_at         TIMESTAMPTZ,
    chore_id             BIGINT        REFERENCES chores (id) ON DELETE SET NULL,
    chore_occurrence     INTEGER,
    created_by_member    BIGINT        NOT NULL REFERENCES group_members (id) ON DELETE CASCADE,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    -- Same guarantee as for recurring bills: an occurrence becomes a task at most once.
    CONSTRAINT tasks_chore_occurrence_key UNIQUE (chore_id, chore_occurrence),
    -- "Done" always says who and when; other statuses never do.
    CONSTRAINT tasks_completion_check CHECK ((status = 'DONE') = (completed_by_member IS NOT NULL AND completed_at IS NOT NULL))
);

CREATE INDEX tasks_group_status_idx ON tasks (group_id, status);
CREATE INDEX tasks_chore_idx ON tasks (chore_id);
