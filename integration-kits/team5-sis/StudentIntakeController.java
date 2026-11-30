package com.university.sis.controller;

import com.university.sis.model.Student;
import com.university.sis.repository.StudentRepository;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * FUNCTIONALITY OF TEAM 5 (Student Registration & Records), WRITTEN BY TEAM 4 (Admissions).
 *
 * The project overview says Admissions "converts accepted applicants into student records in the SIS",
 * and the SIS "owns core student data". Creating the student record is therefore the SIS's job, but
 * Team 5's SIS (github.com/DmitriyIlnytskiy/sdt213_group_project, last change 10/20/26) has no endpoint
 * for it: students only exist as hard-coded demo data. Team 5 had no time to add it before Phase IV,
 * so Team 4 wrote it against their existing model and repository, to be dropped into their project as
 * sis/src/main/java/com/university/sis/controller/StudentIntakeController.java.
 *
 * Contract used by Admissions (HttpSisGateway):
 *   POST /api/sis/students
 *   {"id":"ADM-4","name":"...","email":"...","program":"Computer Science","admissionStatus":"ACCEPTED"}
 *   201 Created - new student record;  200 OK - the student already exists (repeated transfer);
 *   400 - id, name or program missing.
 * Student has no email field yet, so the email is not stored (to do for Team 5).
 */
@RestController
@RequestMapping("/api/sis")
// No @CrossOrigin: only the Admissions server calls this, so web pages in a browser must not be able to.
public class StudentIntakeController {

    private final StudentRepository students;

    public StudentIntakeController(StudentRepository students) {
        this.students = students;
    }

    public record AdmittedStudent(String id, String name, String email, String program, String admissionStatus) {
    }

    @PostMapping("/students")
    public ResponseEntity<?> admit(@RequestBody AdmittedStudent body) {
        if (blank(body.id()) || blank(body.name()) || blank(body.program())) {
            return ResponseEntity.badRequest().body(Map.of("message", "id, name and program are required."));
        }
        Optional<Student> existing = students.findById(body.id().strip());
        if (existing.isPresent()) {
            return ResponseEntity.ok(existing.get());
        }
        Student student = new Student();
        student.setId(body.id().strip());
        student.setName(body.name().strip());
        student.setProgram(body.program().strip());
        student.setGpa(0.0);
        student.setEarnedCredits(0);
        student.setAcademicStanding("Newly admitted");
        student.setCompletedCourses(new HashSet<>());
        student.setCurrentSchedule(new HashSet<>());
        return ResponseEntity.status(HttpStatus.CREATED).body(students.save(student));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
