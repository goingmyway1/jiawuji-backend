package com.jiawuji.auth.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 账号注销时的数据清理，表之间无外键，按业务依赖顺序删除。 */
@Repository
public class AccountCleanupRepository {

    private final JdbcTemplate jdbc;

    public AccountCleanupRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 删除该用户的个人通知数据，不影响家庭共享数据。 */
    public void deleteUserPersonalData(long userId) {
        jdbc.update("DELETE FROM notification_read WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM notification_preference WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM subscribe_message_log WHERE user_id = ?", userId);
    }

    /** 家庭仅剩唯一成员时，删除该家庭及其全部业务数据。 */
    public void deleteFamilyData(long familyId) {
        jdbc.update("""
                DELETE FROM notification_read
                 WHERE notification_id IN (SELECT id FROM notification WHERE family_id = ?)
                """, familyId);
        jdbc.update("DELETE FROM notification WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM notification_preference WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM subscribe_message_log WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM audit_log WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM inventory_log WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM stock WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM stock_batch WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM shopping_list_item WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM item WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM location WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM category WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM family_member WHERE family_id = ?", familyId);
        jdbc.update("DELETE FROM family WHERE id = ?", familyId);
    }
}
