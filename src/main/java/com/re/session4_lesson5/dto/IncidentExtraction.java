package com.re.session4_lesson5.dto;

import java.time.LocalDateTime;

public record IncidentExtraction(

        String orderCode,

        String licensePlate,

        String urgency,

        String incidentType,

        String description,

        LocalDateTime incidentTime

) {
}