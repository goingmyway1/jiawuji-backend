package com.jiawuji.family.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public class FamilyMemberRepository {

    private static final String COLUMNS =
            "id, family_id, user_id, nickname_snapshot, avatar_snapshot, role, status, joined_at";

    private final JdbcTemplate jdbc;

    public FamilyMemberRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 没有成员记录时也能串行化同一用户的创建、加入请求。 */
    public boolean lockActiveUser(long userId) {
        return !jdbc.queryForList("SELECT id FROM app_user WHERE id = ? AND status = 'ACTIVE' FOR UPDATE",
                Long.class, userId).isEmpty();
    }

    public void create(long familyId, long userId, String nickname, String avatar, String role) {
        jdbc.update("""
                INSERT INTO family_member(family_id, user_id, nickname_snapshot, avatar_snapshot, role, status, joined_at)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?)
                """, familyId, userId, nickname, avatar, role, LocalDateTime.now());
    }

    public Optional<MemberRow> findAny(long familyId, long userId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM family_member WHERE family_id = ? AND user_id = ?",
                MemberRow.MAPPER, familyId, userId).stream().findFirst();
    }

    /** 用户当前所在家庭，一个用户同一时间只属于一个家庭。 */
    public Optional<MemberRow> findActiveByUserId(long userId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM family_member WHERE user_id = ? AND status = 'ACTIVE'",
                MemberRow.MAPPER, userId).stream().findFirst();
    }

    /**
     * 在役成员列表。昵称取 app_user 实时值，用户修改昵称后立即生效；
     * 用户注销清空昵称时回落到加入时的快照，保证历史可读。
     */
    public List<MemberRow> listActive(long familyId) {
        return jdbc.query("""
                SELECT fm.id, fm.family_id, fm.user_id,
                       COALESCE(NULLIF(u.nickname, ''), fm.nickname_snapshot) AS nickname_snapshot,
                       fm.avatar_snapshot, fm.role, fm.status, fm.joined_at
                  FROM family_member fm
                  LEFT JOIN app_user u ON u.id = fm.user_id
                 WHERE fm.family_id = ? AND fm.status = 'ACTIVE'
                 ORDER BY fm.joined_at
                """, MemberRow.MAPPER, familyId);
    }

    public int countActive(long familyId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM family_member WHERE family_id = ? AND status = 'ACTIVE'",
                Integer.class, familyId);
        return count == null ? 0 : count;
    }

    public void reactivate(long id, String nickname, String avatar, String role) {
        jdbc.update("""
                UPDATE family_member
                   SET status = 'ACTIVE', nickname_snapshot = ?, avatar_snapshot = ?, role = ?,
                       joined_at = ?, left_at = NULL
                 WHERE id = ?
                """, nickname, avatar, role, LocalDateTime.now(), id);
    }

    public int markLeft(long id) {
        return jdbc.update("UPDATE family_member SET status = 'LEFT', left_at = ? WHERE id = ?",
                LocalDateTime.now(), id);
    }

    public int updateRole(long id, String role) {
        return jdbc.update("UPDATE family_member SET role = ? WHERE id = ?", role, id);
    }

    public record MemberRow(long id, long familyId, long userId, String nickname, String avatar,
                            String role, String status, LocalDateTime joinedAt) {
        static final RowMapper<MemberRow> MAPPER = (rs, rowNum) -> new MemberRow(
                rs.getLong("id"),
                rs.getLong("family_id"),
                rs.getLong("user_id"),
                rs.getString("nickname_snapshot"),
                rs.getString("avatar_snapshot"),
                rs.getString("role"),
                rs.getString("status"),
                rs.getObject("joined_at", LocalDateTime.class));
    }
}
