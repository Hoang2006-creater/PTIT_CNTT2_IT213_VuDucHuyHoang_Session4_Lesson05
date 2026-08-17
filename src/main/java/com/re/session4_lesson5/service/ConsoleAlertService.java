package com.re.session4_lesson5.service;

import com.re.session4_lesson5.entity.IncidentReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ConsoleAlertService {

    private static final Logger log =
            LoggerFactory.getLogger(ConsoleAlertService.class);

    /*
     * Dùng để mô phỏng thiết bị phát cảnh báo bị lỗi.
     *
     * false = hoạt động bình thường
     * true  = giả lập lỗi
     */
    private boolean simulateFailure = false;

    public void sendAlert(IncidentReport incident) {

        if (simulateFailure) {

            throw new RuntimeException(
                    "Simulated alert device failure"
            );
        }

        log.error("");
        log.error("==================================================");
        log.error("             🚨 RED ALERT - INCIDENT 🚨");
        log.error("==================================================");
        log.error(
                "ORDER CODE   : {}",
                incident.getOrderCode()
        );
        log.error(
                "LICENSE PLATE: {}",
                incident.getLicensePlate()
        );
        log.error(
                "INCIDENT TYPE: {}",
                incident.getIncidentType()
        );
        log.error(
                "URGENCY      : {}",
                incident.getUrgency()
        );
        log.error(
                "DESCRIPTION  : {}",
                incident.getDescription()
        );
        log.error(
                "INCIDENT TIME: {}",
                incident.getIncidentTime()
        );
        log.error("==================================================");
        log.error("        🚨 IMMEDIATE ACTION REQUIRED 🚨");
        log.error("==================================================");
        log.error("");
    }

    public void setSimulateFailure(
            boolean simulateFailure
    ) {
        this.simulateFailure = simulateFailure;
    }
}