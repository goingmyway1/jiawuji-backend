package com.jiawuji.family.application;

import com.jiawuji.activity.application.AuditLogService;
import com.jiawuji.auth.application.AuthApplicationService;
import com.jiawuji.catalog.infrastructure.CategoryRepository;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.security.ContentSecurityChecker;
import com.jiawuji.config.AppProperties;
import com.jiawuji.family.domain.InviteCodeGenerator;
import com.jiawuji.family.infrastructure.FamilyMemberRepository;
import com.jiawuji.family.infrastructure.FamilyMemberRepository.MemberRow;
import com.jiawuji.family.infrastructure.FamilyRepository;
import com.jiawuji.family.infrastructure.FamilyRepository.FamilyRow;
import com.jiawuji.notification.application.NotificationApplicationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
public class FamilyApplicationService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final FamilyRepository familyRepository;
    private final FamilyMemberRepository memberRepository;
    private final CategoryRepository categoryRepository;
    private final InviteCodeGenerator inviteCodeGenerator;
    private final AuthApplicationService authApplicationService;
    private final AppProperties properties;
    private final ContentSecurityChecker contentSecurityChecker;
    private final AuditLogService auditLogService;
    private final NotificationApplicationService notificationApplicationService;

    public FamilyApplicationService(FamilyRepository familyRepository,
                                    FamilyMemberRepository memberRepository,
                                    CategoryRepository categoryRepository,
                                    InviteCodeGenerator inviteCodeGenerator,
                                    AuthApplicationService authApplicationService,
                                    AppProperties properties,
                                    ContentSecurityChecker contentSecurityChecker,
                                    AuditLogService auditLogService,
                                    NotificationApplicationService notificationApplicationService) {
        this.familyRepository = familyRepository;
        this.memberRepository = memberRepository;
        this.categoryRepository = categoryRepository;
        this.inviteCodeGenerator = inviteCodeGenerator;
        this.authApplicationService = authApplicationService;
        this.properties = properties;
        this.contentSecurityChecker = contentSecurityChecker;
        this.auditLogService = auditLogService;
        this.notificationApplicationService = notificationApplicationService;
    }

    /** 创建家庭：创建者成为 OWNER，并复制 12 个预设分类。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FamilyView create(long userId, String name, String iconKey) {
        contentSecurityChecker.check(name, userId);
        lockUser(userId);
        if (memberRepository.findActiveByUserId(userId).isPresent()) {
            throw new BizException(ErrorCode.FAMILY_ALREADY_JOINED);
        }
        String inviteCode = nextUniqueCode();
        LocalDateTime expireAt = LocalDateTime.now(ZONE)
                .plusDays(properties.getFamily().getInviteCodeTtlDays());
        long familyId = familyRepository.create(name, iconKey, userId, inviteCode, expireAt,
                properties.getFamily().getMemberLimit());

        AuthApplicationService.UserView user = authApplicationService.getUser(userId);
        memberRepository.create(familyId, userId, user.nickname(), user.avatar(), "OWNER");
        categoryRepository.seedDefaults(familyId);
        auditLogService.record(familyId, userId, "CREATE_FAMILY", "FAMILY", familyId);

        FamilyRow family = requireFamily(familyId);
        return toView(family, "OWNER", 1);
    }

    private void lockUser(long userId) {
        if (!memberRepository.lockActiveUser(userId)) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
    }

    /** 通过邀请码加入家庭，校验有效期与人数上限。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public FamilyView join(long userId, String inviteCode) {
        lockUser(userId);
        MemberRow current = memberRepository.findActiveByUserId(userId).orElse(null);
        FamilyRow family = familyRepository.lockByInviteCode(inviteCode.toUpperCase())
                .orElseThrow(() -> new BizException(ErrorCode.INVITE_CODE_INVALID));
        if (!"ACTIVE".equals(family.status())
                || family.inviteCodeExpireAt().isBefore(LocalDateTime.now(ZONE))) {
            throw new BizException(ErrorCode.INVITE_CODE_INVALID);
        }
        if (current != null) {
            if (current.familyId() == family.id()) {
                return toView(family, current.role(), memberRepository.countActive(family.id()));
            }
            throw new BizException(ErrorCode.FAMILY_ALREADY_JOINED);
        }
        if (memberRepository.countActive(family.id()) >= family.memberLimit()) {
            throw new BizException(ErrorCode.FAMILY_FULL);
        }

        AuthApplicationService.UserView user = authApplicationService.getUser(userId);
        MemberRow existing = memberRepository.findAny(family.id(), userId).orElse(null);
        MemberRow joined;
        if (existing == null) {
            memberRepository.create(family.id(), userId, user.nickname(), user.avatar(), "MEMBER");
            joined = memberRepository.findAny(family.id(), userId).orElse(null);
        } else {
            memberRepository.reactivate(existing.id(), user.nickname(), user.avatar(), "MEMBER");
            joined = memberRepository.findAny(family.id(), userId).orElse(existing);
        }
        auditLogService.record(family.id(), userId, "MEMBER_JOIN", "MEMBER",
                joined == null ? null : joined.id());
        String nickname = user.nickname() == null || user.nickname().isBlank()
                ? "新成员" : user.nickname();
        notificationApplicationService.notifyFamily(family.id(), userId, "成员加入", nickname,
                "MEMBER", "新成员加入", nickname + " 加入了家庭");
        return toView(family, "MEMBER", memberRepository.countActive(family.id()));
    }

    /** 解析当前用户的家庭与角色，所有业务模块据此取 familyId，禁止前端传入。 */
    public Membership requireMembership(long userId) {
        MemberRow member = memberRepository.findActiveByUserId(userId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_MEMBER));
        return new Membership(member.familyId(), member.role());
    }

    /** 当前家庭，未加入任何家庭时返回 NOT_MEMBER。 */
    public FamilyView current(long userId) {
        MemberRow member = memberRepository.findActiveByUserId(userId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_MEMBER));
        return toView(requireFamily(member.familyId()), member.role(),
                memberRepository.countActive(member.familyId()));
    }

    public List<MemberView> members(long userId) {
        MemberRow self = memberRepository.findActiveByUserId(userId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_MEMBER));
        return memberRepository.listActive(self.familyId()).stream()
                .map(m -> new MemberView(m.userId(), m.nickname(), m.avatar(), m.role(),
                        m.joinedAt(), m.userId() == userId))
                .toList();
    }

    /** 仅 OWNER / ADMIN 可刷新邀请码，旧码立即失效。 */
    @Transactional
    public FamilyView refreshInviteCode(long userId) {
        MemberRow member = memberRepository.findActiveByUserId(userId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_MEMBER));
        if (!"OWNER".equals(member.role()) && !"ADMIN".equals(member.role())) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }
        FamilyRow family = requireFamily(member.familyId());
        String code = nextUniqueCode();
        LocalDateTime expireAt = LocalDateTime.now(ZONE)
                .plusDays(properties.getFamily().getInviteCodeTtlDays());
        familyRepository.updateInviteCode(family.id(), code, expireAt);
        return toView(requireFamily(family.id()), member.role(), memberRepository.countActive(family.id()));
    }

    /** 修改家庭名称与图标，仅管理员。 */
    @Transactional
    public FamilyView rename(long userId, String name, String iconKey) {
        MemberRow self = requireMember(userId);
        requireManager(self, "只有管理员可以修改家庭信息");
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "家庭名称不能为空");
        }
        contentSecurityChecker.check(trimmed, userId);
        FamilyRow family = requireFamily(self.familyId());
        String icon = iconKey == null || iconKey.isBlank() ? family.iconKey() : iconKey;
        familyRepository.updateName(family.id(), trimmed, icon);
        auditLogService.record(family.id(), userId, "FAMILY_RENAME", "FAMILY", family.id());
        notificationApplicationService.notifyFamily(family.id(), userId, "家庭改名", memberName(self),
                "FAMILY", "家庭信息更新", "家庭名称已改为「" + trimmed + "」");
        return toView(requireFamily(family.id()), self.role(), memberRepository.countActive(family.id()));
    }

    /** 设置或取消管理员，创建者角色不可变更。 */
    @Transactional
    public void changeRole(long userId, long targetUserId, String role) {
        MemberRow self = requireMember(userId);
        requireManager(self, "只有管理员可以调整成员角色");
        String safeRole = role == null ? "" : role.trim().toUpperCase();
        if (!"ADMIN".equals(safeRole) && !"MEMBER".equals(safeRole)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "不支持的角色");
        }
        if (targetUserId == userId) {
            throw new BizException(ErrorCode.FORBIDDEN, "不能调整自己的角色");
        }
        MemberRow target = requireActiveMember(self.familyId(), targetUserId);
        if ("OWNER".equals(target.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "创建者角色不可修改");
        }
        memberRepository.updateRole(target.id(), safeRole);
        auditLogService.record(self.familyId(), userId, "MEMBER_ROLE", "MEMBER", target.id());
        notificationApplicationService.notifyFamily(self.familyId(), userId, "角色变更",
                memberName(target), "MEMBER", "成员角色变更",
                memberName(target) + ("ADMIN".equals(safeRole) ? " 已成为管理员" : " 已取消管理员"));
    }

    /** 移除成员，创建者不可被移除。 */
    @Transactional
    public void removeMember(long userId, long targetUserId) {
        MemberRow self = requireMember(userId);
        requireManager(self, "只有管理员可以移除成员");
        if (targetUserId == userId) {
            throw new BizException(ErrorCode.PARAM_INVALID, "请使用退出家庭");
        }
        MemberRow target = requireActiveMember(self.familyId(), targetUserId);
        if ("OWNER".equals(target.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "创建者不可被移除");
        }
        memberRepository.markLeft(target.id());
        auditLogService.record(self.familyId(), userId, "MEMBER_REMOVE", "MEMBER", target.id());
        notificationApplicationService.notifyFamily(self.familyId(), userId, "成员移除",
                memberName(target), "MEMBER", "成员已移除", memberName(target) + " 已被移出家庭");
    }

    /** 主动退出家庭，创建者需先转让或解散。 */
    @Transactional
    public void leave(long userId) {
        MemberRow self = requireMember(userId);
        if ("OWNER".equals(self.role())) {
            throw new BizException(ErrorCode.OWNER_MUST_TRANSFER);
        }
        memberRepository.markLeft(self.id());
        auditLogService.record(self.familyId(), userId, "MEMBER_LEAVE", "MEMBER", self.id());
        notificationApplicationService.notifyFamily(self.familyId(), userId, "成员退出",
                memberName(self), "MEMBER", "成员退出", memberName(self) + " 退出了家庭");
    }

    /** 转让创建者，仅创建者可操作。 */
    @Transactional
    public void transferOwner(long userId, long targetUserId) {
        MemberRow self = requireMember(userId);
        if (!"OWNER".equals(self.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "只有创建者可以转让家庭");
        }
        if (targetUserId == userId) {
            throw new BizException(ErrorCode.PARAM_INVALID, "不能转让给自己");
        }
        MemberRow target = requireActiveMember(self.familyId(), targetUserId);
        memberRepository.updateRole(self.id(), "ADMIN");
        memberRepository.updateRole(target.id(), "OWNER");
        familyRepository.updateOwner(self.familyId(), targetUserId);
        auditLogService.record(self.familyId(), userId, "FAMILY_TRANSFER", "MEMBER", target.id());
        notificationApplicationService.notifyFamily(self.familyId(), userId, "创建者变更",
                memberName(target), "FAMILY", "创建者变更", memberName(target) + " 已成为家庭创建者");
    }

    /** 解散家庭：软删除并让全部成员退出，数据保留用于审计。 */
    @Transactional
    public void dissolve(long userId) {
        MemberRow self = requireMember(userId);
        if (!"OWNER".equals(self.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, "只有创建者可以解散家庭");
        }
        for (MemberRow member : memberRepository.listActive(self.familyId())) {
            memberRepository.markLeft(member.id());
        }
        familyRepository.updateStatus(self.familyId(), "DISSOLVED");
        auditLogService.record(self.familyId(), userId, "FAMILY_DISSOLVE", "FAMILY", self.familyId());
    }

    private MemberRow requireMember(long userId) {
        return memberRepository.findActiveByUserId(userId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_MEMBER));
    }

    private MemberRow requireActiveMember(long familyId, long targetUserId) {
        return memberRepository.listActive(familyId).stream()
                .filter(member -> member.userId() == targetUserId)
                .findFirst()
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "成员不存在"));
    }

    private void requireManager(MemberRow member, String message) {
        if (!"OWNER".equals(member.role()) && !"ADMIN".equals(member.role())) {
            throw new BizException(ErrorCode.FORBIDDEN, message);
        }
    }

    private String memberName(MemberRow member) {
        return member.nickname() == null || member.nickname().isBlank()
                ? "成员"
                : member.nickname();
    }

    private FamilyRow requireFamily(long familyId) {
        return familyRepository.findById(familyId)
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "家庭不存在"));
    }

    private String nextUniqueCode() {
        for (int i = 0; i < 5; i++) {
            String code = inviteCodeGenerator.next();
            if (familyRepository.findByInviteCode(code).isEmpty()) {
                return code;
            }
        }
        throw new BizException(ErrorCode.INVITE_CODE_INVALID, "邀请码生成失败，请重试");
    }

    private FamilyView toView(FamilyRow family, String role, int memberCount) {
        return new FamilyView(family.id(), family.name(), family.iconKey(), family.inviteCode(),
                family.inviteCodeExpireAt(), role, memberCount, family.ownerId());
    }

    public record FamilyView(long id, String name, String iconKey, String inviteCode,
                             LocalDateTime inviteCodeExpireAt, String role, int memberCount, long ownerId) {
    }

    /** 服务端解析出的家庭成员身份。 */
    public record Membership(long familyId, String role) {
    }

    public record MemberView(long userId, String nickname, String avatar, String role,
                             LocalDateTime joinedAt, boolean self) {
    }
}
