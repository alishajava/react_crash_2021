-- EXAMPLE of the view the HR / NAC side could expose (their database, their names).
-- Ask them for: the view name, column names, which status codes mean "employed", and a READ-ONLY account.
CREATE VIEW HR_EMP_V AS
SELECT emp_no   AS EMP_NO,
       emp_nm   AS EMP_NM,
       email    AS MAIL,
       dept_nm  AS DEPT_NM,
       pos_nm   AS POS_NM,
       mgr_no   AS MGR_NO,
       stat_cd  AS STAT_CD      -- e.g. W = working, R = retired
  FROM hr_master;
-- GRANT SELECT ON HR_EMP_V TO sso_reader;
