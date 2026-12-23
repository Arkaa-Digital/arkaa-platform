ALTER TABLE human_task ADD COLUMN run_id uuid;
COMMENT ON COLUMN human_task.run_id IS 'Owning process execution for tasks created by the dispatcher.';
