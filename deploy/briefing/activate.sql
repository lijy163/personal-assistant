-- Run once after the local worker has generated previews for the intended account.
BEGIN;
CREATE TEMP TABLE brief_owner AS SELECT DISTINCT user_id FROM personal_access_token
  WHERE scope='brief:worker' AND revoked_at IS NULL AND (expires_at IS NULL OR expires_at>now());
DO $$
BEGIN
  IF (SELECT count(*) FROM brief_owner)<>1 OR
     (SELECT count(DISTINCT kind) FROM brief_run JOIN brief_owner USING(user_id)
       WHERE preview AND status='PREVIEW' AND origin='CODEX')<>3
  THEN RAISE EXCEPTION 'Expected one connected user and three validated local previews'; END IF;
END $$;
UPDATE brief_profile SET enabled=true WHERE user_id IN (SELECT user_id FROM brief_owner);
UPDATE brief_profile SET prompt=prompt||'最后列出未来七天需要提前准备的事项，与今日待办分开。'
 WHERE user_id IN (SELECT user_id FROM brief_owner) AND kind='MORNING' AND prompt NOT LIKE '%未来七天%';
UPDATE scheduler_job SET enabled=false,updated_at=now()
 WHERE user_id IN (SELECT user_id FROM brief_owner) AND job_type='TASK_SUMMARY' AND cron_expression='0 30 8 * * ?';
UPDATE qrtz_triggers SET trigger_state='PAUSED' WHERE trigger_group='personal-assistant' AND trigger_state='WAITING'
 AND trigger_name IN (SELECT 'business-'||id FROM scheduler_job JOIN brief_owner USING(user_id)
 WHERE job_type='TASK_SUMMARY' AND NOT enabled);
COMMIT;
