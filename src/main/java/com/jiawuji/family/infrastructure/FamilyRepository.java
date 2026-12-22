package com.jiawuji.family.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Repository
public class FamilyRepository {

    private static final String COLUMNS =
            "id, name, icon_key, owner_id, invite_code, invite_code_expire_at, member_limit, status";

    private final JdbcTemplate jdbc;
    private final SimpleJdbcInsert insert;

    public FamilyRepository(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.insert = new SimpleJdbcInsert(dataSource)
                .withTableName("family")
                .usingColumns("name", "icon_key", "owner_id", "invite_code",
                        "invite_code_expire_at", "member_limit", "status")
                .usingGeneratedKeyColumns("id");
    }

    public long create(String name, String iconKey, long ownerId, String inviteCode,
                       LocalDateTime inviteCodeExpireAt, int memberLimit) {
        Map<String, Object> params = new HashMap<>();
        params.put("name", name);
        params.put("icon_key", iconKey);
        params.put("owner_id", ownerId);
        params.put("invite_code", inviteCode);
        params.put("invite_code_expire_at", inviteCodeExpireAt);
        params.put("member_limit", memberLimit);
        params.put("status", "ACTIVE");
        return insert.executeAndReturnKey(params).longValue();
    }

    public Optional<FamilyRow> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM family WHERE id = ?", FamilyRow.MAPPER, id).stream().findFirst();
    }

    public Optional<FamilyRow> lockByInviteCode(String inviteCode) {
        return jdbc.query("SELECT " + COLUMNS + " FROM family WHERE invite_code = ? FOR UPDATE",
                FamilyRow.MAPPER, inviteCode).stream().findFirst();
    }

    public Optional<FamilyRow> findByInviteCode(String inviteCode) {
        return jdbc.query("SELECT " + COLUMNS + " FROM family WHERE invite_code = ?", FamilyRow.MAPPER, inviteCode)
                .stream().findFirst();
    }

    public void updateInviteCode(long id, String inviteCode, LocalDateTime expireAt) {
        jdbc.update("UPDATE family SET invite_code = ?, invite_code_expire_at = ? WHERE id = ?",
                inviteCode, expireAt, id);
    }

    public void updateName(long id, String name, String iconKey) {
        jdbc.update("UPDATE family SET name = ?, icon_key = ? WHERE id = ?", name, iconKey, id);
    }

    public void updateStatus(long id, String status) {
        jdbc.update("UPDATE family SET status = ? WHERE id = ?", status, id);
    }

    public int updateOwner(long id, long ownerId) {
        return jdbc.update("UPDATE family SET owner_id = ? WHERE id = ?", ownerId, id);
    }

    public record FamilyRow(long id, String name, String iconKey, long ownerId, String inviteCode,
                            LocalDateTime inviteCodeExpireAt, int memberLimit, String status) {
        static final RowMapper<FamilyRow> MAPPER = (rs, rowNum) -> new FamilyRow(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("icon_key"),
                rs.getLong("owner_id"),
                rs.getString("invite_code"),
                rs.getObject("invite_code_expire_at", LocalDateTime.class),
                rs.getInt("member_limit"),
                rs.getString("status"));
    }
}
