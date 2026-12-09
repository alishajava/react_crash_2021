package com.example.hrsync;

import java.util.Objects;

/** One employee as stored in hr_employee. */
public class HrRecord {
    public String employeeId;
    public String name;
    public String email;
    public String department;
    public String title;
    public String manager;
    public String status;
    public boolean active;

    /** true when the stored row differs from this record (status is kept but not compared, like the Node version) */
    boolean differsFrom(HrRecord o) {
        return !Objects.equals(name, o.name) || !Objects.equals(email, o.email)
            || !Objects.equals(department, o.department) || !Objects.equals(title, o.title)
            || !Objects.equals(manager, o.manager) || active != o.active;
    }
}
