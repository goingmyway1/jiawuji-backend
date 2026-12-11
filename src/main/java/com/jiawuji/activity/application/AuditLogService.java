package com.jiawuji.activity.application;

import com.jiawuji.activity.infrastructure.AuditLogRepository;
import org.springframework.stereotype.Service;

/** 供各模块在写操作成功后记录审计日志。 */
@Service
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;

    public AuditLogService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    public void record(long familyId, long userId, String action, String targetType, Long targetId) {
        auditLogRepository.insert(familyId, userId, action, targetType, targetId);
    }
}
