CREATE TABLE project_plan_versions (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 project_id BIGINT NOT NULL REFERENCES projects(id),
 version INTEGER NOT NULL CHECK(version>0),
 confirmed_by BIGINT NOT NULL REFERENCES project_members(id),
 confirmed_by_name VARCHAR(100) NOT NULL,
 confirmed_at TIMESTAMPTZ NOT NULL,
 reason VARCHAR(1000),
 draft_hash VARCHAR(64) NOT NULL,
 snapshot JSONB NOT NULL,
 warnings JSONB NOT NULL,
 acknowledged_warning_ids JSONB NOT NULL,
 UNIQUE(project_id,version),
 CHECK(version=1 OR (reason IS NOT NULL AND length(trim(reason))>0))
);
CREATE FUNCTION protect_confirmed_project_plan() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 RAISE EXCEPTION 'Confirmed project plans are immutable';
END $$;
CREATE TRIGGER confirmed_plan_immutable BEFORE UPDATE OR DELETE ON project_plan_versions
 FOR EACH ROW EXECUTE FUNCTION protect_confirmed_project_plan();
ALTER TABLE checkin_submissions ADD COLUMN plan_context JSONB;
