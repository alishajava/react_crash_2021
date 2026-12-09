-- local demo only (H2): creates hr_employee if missing
CREATE TABLE IF NOT EXISTS hr_employee (employee_id VARCHAR(50) PRIMARY KEY, name VARCHAR(100), email VARCHAR(200),
  department VARCHAR(200), title VARCHAR(100), manager_id VARCHAR(50), status VARCHAR(50),
  active NUMBER(1) DEFAULT 1 NOT NULL, synced_at TIMESTAMP NOT NULL);
