package com.starcharge.server.owner;

import com.starcharge.server.admin.MembershipLevels;
import com.starcharge.server.admin.MembershipLevels.LevelDefinition;
import com.starcharge.server.admin.MembershipLevels.LevelGuide;
import com.starcharge.server.admin.MembershipLevels.LevelGuidePage;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigInteger;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OwnerMembershipLevels {
    private final MembershipLevels levels;
    private final OwnerGrowth growth;

    OwnerMembershipLevels(MembershipLevels levels, OwnerGrowth growth) {
        this.levels = levels;
        this.growth = growth;
    }

    @Schema(type = "object", nullable = true, description = "下一级及升级差额；已达最高级时为 null")
    public static class LevelUpgrade {
        public final int rank, minGrowth;
        public final String name;

        @Schema(description = "距下一级尚缺的成长值（整数字符串）")
        public final String remainingGrowth;

        LevelUpgrade(LevelDefinition level, BigInteger balance) {
            rank = level.rank;
            minGrowth = level.minGrowth;
            name = level.name;
            remainingGrowth = BigInteger.valueOf(minGrowth).subtract(balance).toString();
        }
    }

    public static class LevelProgress {
        public final String tenantId, operatorName;
        public final int revision;

        @Schema(description = "本人在该运营商的成长值余额（整数字符串）")
        public final String balance;

        public final LevelDefinition currentLevel;
        public final LevelUpgrade nextLevel;

        LevelProgress(LevelGuide guide, String balance) {
            tenantId = guide.tenantId;
            operatorName = guide.operatorName;
            revision = guide.revision;
            this.balance = balance;
            BigInteger total = new BigInteger(balance);
            LevelDefinition current = guide.levels.get(0), next = null;
            for (LevelDefinition level : guide.levels) {
                if (BigInteger.valueOf(level.minGrowth).compareTo(total) > 0) {
                    next = level;
                    break;
                }
                current = level;
            }
            currentLevel = current;
            nextLevel = next == null ? null : new LevelUpgrade(next, total);
        }
    }

    public static class LevelProgressPage {
        public final List<LevelProgress> items;

        @Schema(nullable = true)
        public final String nextAfterId;

        LevelProgressPage(List<LevelProgress> items, String nextAfterId) {
            this.items = items;
            this.nextAfterId = nextAfterId;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LevelProgressPage list(long owner, Long tenant, long after, int size) {
        LevelGuidePage page = levels.catalog(tenant, after, size);
        List<Long> tenants = new ArrayList<>();
        for (LevelGuide guide : page.items) tenants.add(Long.valueOf(guide.tenantId));
        Map<String, String> balances = new HashMap<>();
        for (OwnerGrowth.GrowthAccount account : growth.balances(owner, tenants))
            balances.put(account.tenantId, account.balance);
        List<LevelProgress> items = new ArrayList<>();
        for (LevelGuide guide : page.items)
            items.add(new LevelProgress(guide, balances.getOrDefault(guide.tenantId, "0")));
        return new LevelProgressPage(items, page.nextAfterId);
    }
}
