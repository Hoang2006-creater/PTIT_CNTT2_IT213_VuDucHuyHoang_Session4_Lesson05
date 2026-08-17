package com.re.session4_lesson5.service;

import com.re.session4_lesson5.dto.IncidentExtraction;
import com.re.session4_lesson5.entity.IncidentReport;
import com.re.session4_lesson5.entity.NotificationStatus;
import com.re.session4_lesson5.repository.IncidentRepository;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.regex.Pattern;

@Service
public class IncidentETLService {

    private static final Logger log =
            LoggerFactory.getLogger(IncidentETLService.class);

    private static final Set<String> VALID_URGENCY =
            Set.of(
                    "LOW",
                    "MEDIUM",
                    "HIGH",
                    "CRITICAL"
            );

    private static final Pattern LICENSE_PLATE_PATTERN =
            Pattern.compile(
                    "^[0-9]{2}[A-Z]{1,2}[- ]?[0-9]{3,5}(\\.[0-9]{2})?$"
            );

    private final ChatModel chatModel;

    private final IncidentRepository repository;

    private final ConsoleAlertService consoleAlertService;

    public IncidentETLService(
            ChatModel chatModel,
            IncidentRepository repository,
            ConsoleAlertService consoleAlertService
    ) {
        this.chatModel = chatModel;
        this.repository = repository;
        this.consoleAlertService = consoleAlertService;
    }

    /*
     * ==========================================================
     * PHASE 1
     * ==========================================================
     *
     * Transaction này chỉ chịu trách nhiệm:
     *
     * LLM -> Parse -> Validate -> Save DB
     *
     * Sau khi method kết thúc thành công,
     * transaction được commit.
     */
    @Transactional
    public IncidentReport saveIncident(
            IncidentExtraction dto
    ) {

        validateIncidentExtraction(dto);

        IncidentReport entity =
                new IncidentReport();

        entity.setOrderCode(
                dto.orderCode().trim()
        );

        entity.setLicensePlate(
                dto.licensePlate()
                        .trim()
                        .toUpperCase()
        );

        entity.setUrgency(
                dto.urgency()
                        .trim()
                        .toUpperCase()
        );

        entity.setIncidentType(
                dto.incidentType()
        );

        entity.setDescription(
                dto.description()
        );

        entity.setIncidentTime(
                dto.incidentTime()
        );

        /*
         * Nếu HIGH / CRITICAL thì cần notification.
         *
         * PENDING có nghĩa là Incident đã lưu,
         * nhưng notification chưa hoàn thành.
         */
        if (isEmergency(entity.getUrgency())) {

            entity.setNotificationStatus(
                    NotificationStatus.PENDING
            );

        } else {

            entity.setNotificationStatus(
                    NotificationStatus.NOT_REQUIRED
            );
        }

        IncidentReport saved =
                repository.save(entity);

        log.info(
                "PHASE 1 COMMITTED. incidentId={}, orderCode={}, urgency={}, notificationStatus={}",
                saved.getId(),
                saved.getOrderCode(),
                saved.getUrgency(),
                saved.getNotificationStatus()
        );

        return saved;
    }

    /*
     * ==========================================================
     * END-TO-END WORKFLOW
     * ==========================================================
     */
    public IncidentReport processReport(
            String rawMessage
    ) {

        log.info(
                "Starting Incident ETL workflow. rawMessageLength={}",
                rawMessage != null
                        ? rawMessage.length()
                        : 0
        );

        try {

            /*
             * 1. Gọi LLM và bóc tách.
             */
            IncidentExtraction dto =
                    extractIncident(rawMessage);

            /*
             * 2. PHASE 1:
             *    Save Incident vào DB.
             */
            IncidentReport incident =
                    saveIncident(dto);

            /*
             * 3. Nếu LOW / MEDIUM:
             *    Không cần cảnh báo.
             */
            if (!isEmergency(
                    incident.getUrgency()
            )) {

                log.info(
                        "Notification not required. incidentId={}, urgency={}",
                        incident.getId(),
                        incident.getUrgency()
                );

                return incident;
            }

            /*
             * 4. PHASE 2:
             *    Phát cảnh báo.
             *
             * QUAN TRỌNG:
             * try-catch được đặt riêng để lỗi
             * ConsoleAlertService không làm mất
             * IncidentReport đã lưu.
             */
            try {

                log.info(
                        "Starting emergency notification. incidentId={}, urgency={}",
                        incident.getId(),
                        incident.getUrgency()
                );

                consoleAlertService.sendAlert(
                        incident
                );

                /*
                 * Alert thành công.
                 */
                updateNotificationStatus(
                        incident.getId(),
                        NotificationStatus.SUCCESS
                );

                incident.setNotificationStatus(
                        NotificationStatus.SUCCESS
                );

                log.info(
                        "PHASE 2 SUCCESS. incidentId={}, notificationStatus=SUCCESS",
                        incident.getId()
                );

            } catch (Exception alertException) {

                /*
                 * Alert lỗi nhưng KHÔNG throw ra ngoài.
                 *
                 * Incident vẫn tồn tại trong DB.
                 */
                log.error(
                        "PHASE 2 FAILED. incidentId={}, orderCode={}, errorType={}, errorMessage={}",
                        incident.getId(),
                        incident.getOrderCode(),
                        alertException
                                .getClass()
                                .getSimpleName(),
                        alertException.getMessage(),
                        alertException
                );

                /*
                 * Đánh dấu FAILED để nhân viên kỹ thuật
                 * có thể tra cứu và retry thủ công.
                 */
                updateNotificationStatus(
                        incident.getId(),
                        NotificationStatus.FAILED
                );

                incident.setNotificationStatus(
                        NotificationStatus.FAILED
                );
            }

            return incident;

        } catch (Exception ex) {

            /*
             * Đây là lỗi Phase 1 hoặc lỗi nghiệp vụ.
             *
             * Ví dụ:
             * - AI parse lỗi
             * - Validation lỗi
             * - Database lỗi
             *
             * Những lỗi này phải được throw ra ngoài
             * để transaction Phase 1 rollback.
             */
            log.error(
                    "Incident ETL workflow failed. rawMessage={}, errorType={}, errorMessage={}",
                    rawMessage,
                    ex.getClass().getSimpleName(),
                    ex.getMessage(),
                    ex
            );

            throw ex;
        }
    }

    /*
     * ==========================================================
     * LLM EXTRACTION
     * ==========================================================
     */
    private IncidentExtraction extractIncident(
            String rawMessage
    ) {

        if (rawMessage == null
                || rawMessage.isBlank()) {

            throw new IllegalArgumentException(
                    "rawMessage must not be empty"
            );
        }

        BeanOutputConverter<IncidentExtraction>
                converter =
                new BeanOutputConverter<>(
                        IncidentExtraction.class
                );

        String formatInstructions =
                converter.getFormatInstructions();

        Prompt prompt = new Prompt(
                """
                Phân tích tin nhắn sự cố Logistics.

                Chỉ lấy dữ liệu thực sự có trong tin nhắn.
                Không tự bịa dữ liệu.

                Tin nhắn:
                %s

                %s
                """.formatted(
                        rawMessage,
                        formatInstructions
                )
        );

        String response =
                chatModel
                        .call(prompt)
                        .getResult()
                        .getOutput()
                        .getContent();

        String cleanedResponse =
                cleanAIResponse(response);

        IncidentExtraction dto =
                converter.convert(
                        cleanedResponse
                );

        if (dto == null) {

            throw new IllegalArgumentException(
                    "AI returned null IncidentExtraction"
            );
        }

        log.info(
                "AI parsing successful. orderCode={}, licensePlate={}, urgency={}",
                dto.orderCode(),
                dto.licensePlate(),
                dto.urgency()
        );

        return dto;
    }

    /*
     * ==========================================================
     * CLEAN AI RESPONSE
     * ==========================================================
     */
    private String cleanAIResponse(
            String response
    ) {

        if (response == null
                || response.isBlank()) {

            throw new IllegalArgumentException(
                    "AI response is empty"
            );
        }

        String cleaned =
                response.trim();

        /*
         * Remove:
         *
         * ```json
         * ...
         * ```
         */
        cleaned = cleaned.replaceFirst(
                "^```(?:json|JSON)?\\s*",
                ""
        );

        cleaned = cleaned.replaceFirst(
                "\\s*```$",
                ""
        );

        /*
         * Nếu AI trả thêm text bên ngoài JSON,
         * lấy phần JSON.
         */
        int start =
                cleaned.indexOf("{");

        int end =
                cleaned.lastIndexOf("}");

        if (start >= 0 && end > start) {

            cleaned =
                    cleaned.substring(
                            start,
                            end + 1
                    );
        }

        return cleaned.trim();
    }

    /*
     * ==========================================================
     * DEFENSIVE VALIDATION
     * ==========================================================
     */
    private void validateIncidentExtraction(
            IncidentExtraction dto
    ) {

        if (dto == null) {

            throw new IllegalArgumentException(
                    "IncidentExtraction must not be null"
            );
        }

        if (dto.orderCode() == null
                || dto.orderCode().isBlank()) {

            throw new IllegalArgumentException(
                    "orderCode must not be empty"
            );
        }

        if (dto.licensePlate() == null
                || dto.licensePlate().isBlank()) {

            throw new IllegalArgumentException(
                    "licensePlate must not be empty"
            );
        }

        String licensePlate =
                dto.licensePlate()
                        .trim()
                        .toUpperCase();

        if (!LICENSE_PLATE_PATTERN
                .matcher(licensePlate)
                .matches()) {

            throw new IllegalArgumentException(
                    "Invalid license plate: "
                            + dto.licensePlate()
            );
        }

        if (dto.urgency() == null
                || dto.urgency().isBlank()) {

            throw new IllegalArgumentException(
                    "urgency must not be empty"
            );
        }

        String urgency =
                dto.urgency()
                        .trim()
                        .toUpperCase();

        if (!VALID_URGENCY.contains(
                urgency
        )) {

            throw new IllegalArgumentException(
                    "Invalid urgency: "
                            + urgency
            );
        }

        if (dto.incidentType() == null
                || dto.incidentType().isBlank()) {

            throw new IllegalArgumentException(
                    "incidentType must not be empty"
            );
        }
    }

    private boolean isEmergency(
            String urgency
    ) {

        return "HIGH".equalsIgnoreCase(
                urgency
        )
                || "CRITICAL".equalsIgnoreCase(
                urgency
        );
    }

    /*
     * ==========================================================
     * PHASE 2 UPDATE
     * ==========================================================
     *
     * Transaction riêng để cập nhật trạng thái.
     *
     * REQUIRES_NEW giúp Phase 2 có transaction riêng,
     * không phụ thuộc transaction Phase 1.
     */
    @Transactional(
            jakarta.transaction.Transactional.TxType.REQUIRES_NEW
    )
    public void updateNotificationStatus(
            Long incidentId,
            NotificationStatus status
    ) {

        IncidentReport incident =
                repository.findById(incidentId)
                        .orElseThrow(
                                () -> new IllegalArgumentException(
                                        "Incident not found: "
                                                + incidentId
                                )
                        );

        incident.setNotificationStatus(
                status
        );

        repository.save(incident);

        log.info(
                "Notification status updated. incidentId={}, status={}",
                incidentId,
                status
        );
    }
}