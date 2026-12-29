package com.warehouse.ledger;

import com.warehouse.entity.User;
import com.warehouse.entity.UserRole;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.BranchGrant;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.enums.ledger.LedgerLevel;
import com.warehouse.repository.UserRepository;
import com.warehouse.repository.ledger.BranchGrantRepository;
import com.warehouse.repository.ledger.BranchRepository;
import com.warehouse.repository.ledger.CashRegisterRepository;
import com.warehouse.service.ledger.LedgerClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.when;

/**
 * Günlük testlerinin ortak kurulumu. Saat sabitlenir; kilit ve ileri tarih kuralları
 * testin çalıştığı güne bağlı kalmaz.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
public abstract class LedgerTestBase {

    protected static final LocalDate TODAY = LocalDate.of(2026, 12, 28);
    private static final LocalDate OPENING_DATE = LocalDate.of(2026, 12, 1);

    @MockBean
    protected LedgerClock clock;

    @Autowired
    protected UserRepository userRepository;
    @Autowired
    protected BranchRepository branchRepository;
    @Autowired
    protected CashRegisterRepository cashRegisterRepository;
    @Autowired
    protected BranchGrantRepository branchGrantRepository;

    @BeforeEach
    void fixClock() {
        when(clock.today()).thenReturn(TODAY);
        when(clock.now()).thenReturn(TODAY.atTime(12, 0));
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    protected static void login(String username, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                username, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    protected Branch branch(String name) {
        Branch branch = new Branch();
        branch.setName(name);
        return branchRepository.save(branch);
    }

    protected CashRegister register(Branch branch, BigDecimal openingCash) {
        CashRegister register = new CashRegister();
        register.setBranch(branch);
        register.setName(branch.getName() + " kasa");
        register.setOpeningCash(openingCash);
        register.setOpeningDate(OPENING_DATE);
        return cashRegisterRepository.save(register);
    }

    protected User user(String username) {
        return userRepository.findByUsername(username).orElseGet(() -> {
            User user = new User();
            user.setUsername(username);
            user.setPasswordHash("unused");
            user.setRole(UserRole.FINANCE);
            return userRepository.save(user);
        });
    }

    protected BranchGrant grant(String username, Branch branch, LedgerLevel level) {
        BranchGrant grant = new BranchGrant();
        grant.setUserId(user(username).getId());
        grant.setBranch(branch);
        grant.setLevel(level);
        return branchGrantRepository.save(grant);
    }
}
