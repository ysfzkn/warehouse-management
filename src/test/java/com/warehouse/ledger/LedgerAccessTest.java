package com.warehouse.ledger;

import com.warehouse.entity.UserRole;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.service.UserService;
import com.warehouse.service.ledger.LedgerAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static com.warehouse.enums.ledger.LedgerLevel.MANAGE;
import static com.warehouse.enums.ledger.LedgerLevel.RECORD;
import static com.warehouse.enums.ledger.LedgerLevel.VIEW;
import static com.warehouse.exception.ErrorCode.RESOURCE_NOT_FOUND;
import static com.warehouse.exception.ErrorCode.UNAUTHORIZED_ACTION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Bir kişinin yetkisi olmayan mağazayı görmesi modülün başarısız sayıldığı durumlardan biri.
 * Sonraki bütün servisler görünürlüğü ve yetkiyi buradan sorar.
 */
class LedgerAccessTest extends LedgerTestBase {

    @Autowired
    private LedgerAccess access;
    @Autowired
    private UserService userService;

    private Branch merkez;
    private Branch sube;

    @BeforeEach
    void branches() {
        merkez = branch("Merkez");
        sube = branch("Şube");
    }

    @Test
    void adminSeesEveryBranch() {
        login("admin", "ADMIN");

        assertThat(access.visibleBranchIds()).contains(merkez.getId(), sube.getId());
        assertThatCode(() -> access.require(sube.getId(), MANAGE)).doesNotThrowAnyException();
        assertThatCode(access::requireAdmin).doesNotThrowAnyException();
        assertThat(access.hasAnyAccess()).isTrue();
    }

    @Test
    void staffSeesOnlyGrantedBranch() {
        grant("ayse", merkez, RECORD);
        grant("mehmet", sube, MANAGE);
        login("ayse", "FINANCE");

        assertThat(access.visibleBranchIds()).containsExactly(merkez.getId());
        assertThat(access.levelFor(merkez.getId())).contains(RECORD);
        assertThat(access.levelFor(sube.getId())).isEmpty();
        assertThatCode(() -> access.require(merkez.getId(), VIEW)).doesNotThrowAnyException();
        assertThatCode(() -> access.require(merkez.getId(), RECORD)).doesNotThrowAnyException();
        assertThatThrownBy(() -> access.require(merkez.getId(), MANAGE))
                .extracting("errorCode").isEqualTo(UNAUTHORIZED_ACTION);
        assertThatThrownBy(() -> access.require(sube.getId(), VIEW))
                .extracting("errorCode").isEqualTo(RESOURCE_NOT_FOUND);
        assertThatThrownBy(access::requireAdmin)
                .extracting("errorCode").isEqualTo(UNAUTHORIZED_ACTION);
    }

    @Test
    void staffWithoutAnyGrantHasNoAccess() {
        user("ayse");
        login("ayse", "STOCK_IN");

        assertThat(access.hasAnyAccess()).isFalse();
        assertThat(access.visibleBranchIds()).isEmpty();
    }

    @Test
    void revokedGrantTakesEffectImmediately() {
        BranchGrant grant = grant("ayse", merkez, MANAGE);
        login("ayse", "FINANCE");
        assertThat(access.visibleBranchIds()).containsExactly(merkez.getId());

        branchGrantRepository.delete(grant);

        assertThat(access.visibleBranchIds()).isEmpty();
        assertThat(access.hasAnyAccess()).isFalse();
    }

    @Test
    void deletingUserRemovesGrants() {
        grant("ayse", merkez, RECORD);
        grant("mehmet", sube, VIEW);
        Long ayse = user("ayse").getId();

        userService.deleteUser(ayse);

        assertThat(branchGrantRepository.findByUserId(ayse)).isEmpty();
        assertThat(branchGrantRepository.findByUserId(user("mehmet").getId())).hasSize(1);
    }

    /** Yöneticinin yetkileri tabloda gizlidir; kalsalardı rolü indirilince kimse vermeden geri gelirdi. */
    @Test
    void grantsFromBeforeAPromotionDoNotReturnAfterDemotion() {
        grant("ayse", merkez, MANAGE);
        grant("mehmet", sube, VIEW);
        Long ayse = user("ayse").getId();

        userService.changeRole(ayse, UserRole.ADMIN);
        userService.changeRole(ayse, UserRole.STOCK_IN);
        login("ayse", "STOCK_IN");

        assertThat(access.hasAnyAccess()).as("eski yetki geri gelmemeli").isFalse();
        assertThat(access.visibleBranchIds()).isEmpty();
        assertThat(branchGrantRepository.findByUserId(user("mehmet").getId())).hasSize(1);
    }

    @Test
    void changingToAnotherStaffRoleKeepsGrants() {
        grant("ayse", merkez, RECORD);

        userService.changeRole(user("ayse").getId(), UserRole.STOCK_OUT);
        login("ayse", "STOCK_OUT");

        assertThat(access.visibleBranchIds()).containsExactly(merkez.getId());
    }
}
