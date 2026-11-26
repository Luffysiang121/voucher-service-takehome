package com.prizm.campaign;

import com.prizm.campaign.dto.RedeemResponse;
import com.prizm.campaign.repository.RedemptionRepository;
import com.prizm.campaign.service.VoucherService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Not @Transactional: the threads need real commits. The context (and its H2 database)
// is thrown away afterwards so other test classes get fresh seed data.
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class VoucherConcurrencyTest {

    @Autowired
    private VoucherService voucherService;

    @Autowired
    private RedemptionRepository redemptionRepository;

    @Test
    void concurrentRedemptionsCannotExceedPerUserLimit() throws Exception {
        // user-99 has exactly one slot left in campaign 1. Fire two redemptions at once.
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<RedeemResponse>> calls = List.of(
                    () -> { start.await(); return voucherService.redeem("RAYA-0002", "user-99"); },
                    () -> { start.await(); return voucherService.redeem("RAYA-0003", "user-99"); });
            List<Future<RedeemResponse>> futures = calls.stream().map(pool::submit).toList();
            start.countDown();

            long ok = 0;
            for (Future<RedeemResponse> f : futures) {
                if ("OK".equals(f.get(30, TimeUnit.SECONDS).getResult())) ok++;
            }
            assertEquals(1, ok);
            assertEquals(2, redemptionRepository.countCountedRedemptions(1L, "user-99"));
        } finally {
            pool.shutdownNow();
        }
    }
}
