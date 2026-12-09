-- local demo only (H2): a fake HR database with the view HRADM.HR_EMP_V
CREATE TABLE IF NOT EXISTS hr_master (emp_no VARCHAR(20), emp_nm VARCHAR(50), email VARCHAR(100), dept_nm VARCHAR(50),
  pos_nm VARCHAR(50), mgr_no VARCHAR(20), stat_cd VARCHAR(5));
DELETE FROM hr_master;
INSERT INTO hr_master VALUES ('E1001','홍길동','hong@corp.example','개발팀','과장',NULL,'W');
INSERT INTO hr_master VALUES ('E1002','김영희','kim@corp.example','인사팀','대리','E1001','W');
INSERT INTO hr_master VALUES ('E1003','이철수','lee@corp.example','영업팀','사원','E1001','R');
CREATE SCHEMA IF NOT EXISTS HRADM;
CREATE OR REPLACE VIEW HRADM.HR_EMP_V AS SELECT emp_no AS EMP_NO, emp_nm AS EMP_NM, email AS MAIL, dept_nm AS DEPT_NM,
  pos_nm AS POS_NM, mgr_no AS MGR_NO, stat_cd AS STAT_CD FROM hr_master;
