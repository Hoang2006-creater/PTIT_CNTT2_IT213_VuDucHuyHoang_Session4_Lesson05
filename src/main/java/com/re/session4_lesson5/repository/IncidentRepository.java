package com.re.session4_lesson5.repository;

import com.re.session4_lesson5.entity.IncidentReport;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IncidentRepository
        extends JpaRepository<IncidentReport, Long> {
}