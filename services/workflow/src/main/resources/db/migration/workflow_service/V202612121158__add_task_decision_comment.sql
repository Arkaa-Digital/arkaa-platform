ALTER TABLE human_task ADD COLUMN decision_comment text;
ALTER TABLE human_task ADD CONSTRAINT ck_human_task__decision_comment
    CHECK (decision_comment IS NULL OR decision IS NOT NULL);
COMMENT ON COLUMN human_task.decision_comment IS 'Comment supplied with the recorded task decision.';
COMMENT ON TABLE human_task IS 'Facility-scoped workflow tasks assigned to a user or role.';
