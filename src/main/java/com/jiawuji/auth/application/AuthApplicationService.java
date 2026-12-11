package com.jiawuji.auth.application;

import com.jiawuji.auth.domain.RandomNicknameGenerator;
import com.jiawuji.auth.domain.WxClient;
import com.jiawuji.auth.infrastructure.AccountCleanupRepository;
import com.jiawuji.auth.infrastructure.UserRepository;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.security.ContentSecurityChecker;
import com.jiawuji.common.security.JwtProvider;
import com.jiawuji.config.AppProperties;
import com.jiawuji.family.infrastructure.FamilyMemberRepository;
import com.jiawuji.family.infrastructure.FamilyMemberRepository.MemberRow;
import com.jiawuji.family.infrastructure.FamilyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;

@Service
public class AuthApplicationService {

    private static final Logger log = LoggerFactory.getLogger(AuthApplicationService.class);
    private static final String DENY_KEY_PREFIX = "auth:deny:";

    private final WxClient wxClient;
    private final UserRepository userRepository;
    private final JwtProvider jwtProvider;
    private final FamilyMemberRepository memberRepository;
    private final FamilyRepository familyRepository;
    private final AccountCleanupRepository cleanupRepository;
    private final StringRedisTemplate redis;
    private final AppProperties properties;
    private final ContentSecurityChecker contentSecurityChecker;

    public AuthApplicationService(WxClient wxClient, UserRepository userRepository, JwtProvider jwtProvider,
                                  FamilyMemberRepository memberRepository, FamilyRepository familyRepository,
                                  AccountCleanupRepository cleanupRepository, StringRedisTemplate redis,
                                  AppProperties properties, ContentSecurityChecker contentSecurityChecker) {
        this.wxClient = wxClient;
        this.userRepository = userRepository;
        this.jwtProvider = jwtProvider;
        this.memberRepository = memberRepository;
        this.familyRepository = familyRepository;
        this.cleanupRepository = cleanupRepository;
        this.redis = redis;
        this.properties = properties;
        this.contentSecurityChecker = contentSecurityChecker;
    }

    /** 微信授权登录：code 换 openid，首次登录自动建档，返回 JWT。 */
    @Transactional
    public LoginResult login(String code) {
        WxClient.WxSession session = wxClient.code2Session(code);
        UserRepository.UserRow user = userRepository.findByOpenid(session.openid())
                .orElseGet(() -> {
                    long id = userRepository.create(session.openid(), session.unionid(),
                            RandomNicknameGenerator.next());
                    return userRepository.findById(id)
                            .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "用户创建失败"));
                });
        if (!"ACTIVE".equals(user.status())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号已被禁用");
        }
        String nickname = user.nickname();
        if (nickname.isBlank()) {
            // 功能上线前注册的账号没有昵称，登录时补一个随机昵称
            nickname = RandomNicknameGenerator.next();
            userRepository.updateNickname(user.id(), nickname);
        }
        return new LoginResult(jwtProvider.issue(user.id()),
                new UserView(user.id(), nickname, user.avatar()));
    }

    /** 获取当前用户昵称。 */
    public NicknameView getNickname(long userId) {
        return new NicknameView(userId, getUser(userId).nickname());
    }

    /** 修改昵称。成员列表与操作历史读取时 JOIN 用户表，无需同步快照。 */
    @Transactional
    public NicknameView updateNickname(long userId, String nickname) {
        String trimmed = nickname.trim();
        contentSecurityChecker.check(trimmed, userId);
        userRepository.updateNickname(userId, trimmed);
        return new NicknameView(userId, trimmed);
    }

    public UserView getUser(long userId) {
        return userRepository.findById(userId)
                .map(this::toView)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "用户不存在"));
    }

    /**
     * 账号注销：退出家庭、清理个人数据、匿名化账号，并让旧 token 立即失效。
     * 家庭还有其他成员时保留家庭数据，并把 OWNER 转给最早加入的成员。
     */
    @Transactional
    public void deleteAccount(long userId) {
        MemberRow member = memberRepository.findActiveByUserId(userId).orElse(null);
        if (member != null) {
            List<MemberRow> others = memberRepository.listActive(member.familyId()).stream()
                    .filter(row -> row.userId() != userId)
                    .toList();
            if ("OWNER".equals(member.role()) && !others.isEmpty()) {
                MemberRow successor = others.get(0);
                memberRepository.updateRole(successor.id(), "OWNER");
                familyRepository.updateOwner(member.familyId(), successor.userId());
            }
            cleanupRepository.deleteUserPersonalData(userId);
            memberRepository.markLeft(member.id());
            if (others.isEmpty()) {
                cleanupRepository.deleteFamilyData(member.familyId());
            }
        } else {
            cleanupRepository.deleteUserPersonalData(userId);
        }
        userRepository.anonymize(userId);
        try {
            redis.opsForValue().set(DENY_KEY_PREFIX + userId, "1",
                    Duration.ofDays(properties.getJwt().getExpireDays()));
        } catch (RuntimeException ex) {
            log.warn("写入注销用户 token 失效名单失败，userId={}", userId, ex);
        }
    }

    private UserView toView(UserRepository.UserRow row) {
        return new UserView(row.id(), row.nickname(), row.avatar());
    }

    public record LoginResult(String token, UserView user) {
    }

    public record UserView(long id, String nickname, String avatar) {
    }

    public record NicknameView(long id, String nickname) {
    }
}
