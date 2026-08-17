package com.re.session4_lesson5.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
public enum NotificationStatus {

    PENDING,

    SUCCESS,

    FAILED,

    NOT_REQUIRED
}