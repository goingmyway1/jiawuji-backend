package com.jiawuji.auth.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Repository
public class UserRepository {

    private static final String COLUMNS = "id, openid, nickname, avatar_url, status";

    private final JdbcTemplate jdbc;
    private final SimpleJdbcInsert insert;

    public UserRepository(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.insert = new SimpleJdbcInsert(dataSource)
                .withTableName("app_user")
                .usingColumns("openid", "unionid", "nickname", "avatar_url", "status")
                .usingGeneratedKeyColumns("id");
    }

    public Optional<UserRow> findByOpenid(String openid) {
        return jdbc.query("SELECT " + COLUMNS + " FROM app_user WHERE openid = ?", UserRow.MAPPER, openid)
                .stream().findFirst();
    }

    public Optional<UserRow> findById(long id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM app_user WHERE id = ?", UserRow.MAPPER, id)
                .stream().findFirst();
    }

    public long create(String openid, String unionid, String nickname) {
        Map<String, Object> params = new HashMap<>();
        params.put("openid", openid);
        params.put("unionid", unionid);
        params.put("nickname", nickname);
        params.put("avatar_url", "");
        params.put("status", "ACTIVE");
        return insert.executeAndReturnKey(params).longValue();
    }

    public void updateNickname(long id, String nickname) {
        jdbc.update("UPDATE app_user SET nickname = ? WHERE id = ?", nickname, id);
    }

    /** 账号注销：openid 换为不可逆随机值，清空昵称头像，标记 DELETED。 */
    public void anonymize(long id) {
        jdbc.update("""
                UPDATE app_user
                   SET openid = CONCAT('deleted_', id, '_', REPLACE(UUID(), '-', '')),
                       unionid = NULL,
                       nickname = '',
                       avatar_url = '',
                       status = 'DELETED'
                 WHERE id = ?
                """, id);
    }

    public record UserRow(long id, String openid, String nickname, String avatar, String status) {
        static final org.springframework.jdbc.core.RowMapper<UserRow> MAPPER =
                (rs, rowNum) -> new UserRow(rs.getLong("id"), rs.getString("openid"),
                        rs.getString("nickname"), rs.getString("avatar_url"), rs.getString("status"));
    }
}
