package com.warehouse.ledger;

import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class LedgerAssertions {

    private LedgerAssertions() {
    }

    static void assertRejected(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(WarehouseManagementException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
