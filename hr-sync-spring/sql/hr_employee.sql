-- Target table read by the business systems. Run once on YOUR database (pick the block for it).
-- The sync batch only does SELECT / INSERT / UPDATE on this table.

-- Oracle
CREATE TABLE hr_employee (
  employee_id VARCHAR2(50)  PRIMARY KEY,
  name        VARCHAR2(100),
  email       VARCHAR2(200),
  department  VARCHAR2(200),
  title       VARCHAR2(100),
  manager_id  VARCHAR2(50),
  status      VARCHAR2(50),
  active      NUMBER(1)     DEFAULT 1 NOT NULL,
  synced_at   TIMESTAMP     NOT NULL
);
CREATE INDEX ix_hr_employee_email ON hr_employee(email);

-- MSSQL / MySQL / MariaDB / PostgreSQL / H2: same columns with VARCHAR / INT
-- CREATE TABLE hr_employee (
--   employee_id VARCHAR(50) PRIMARY KEY,
--   name VARCHAR(100), email VARCHAR(200), department VARCHAR(200), title VARCHAR(100),
--   manager_id VARCHAR(50), status VARCHAR(50),
--   active INT DEFAULT 1 NOT NULL,
--   synced_at TIMESTAMP NOT NULL          -- MSSQL: DATETIME2
-- );
-- CREATE INDEX ix_hr_employee_email ON hr_employee(email);

-- Account for the batch: SELECT, INSERT, UPDATE on hr_employee (no DELETE, no DDL).
-- Business systems: SELECT only.
