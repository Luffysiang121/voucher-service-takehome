package com.prizm.campaign;

import com.prizm.campaign.dto.RedeemResponse;
import com.prizm.campaign.model.Campaign;
import com.prizm.campaign.repository.CampaignRepository;
import com.prizm.campaign.service.VoucherService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Each test rolls back, so tests don't see each other's redemptions in the shared H2 database.
@SpringBootTest
@Transactional
class VoucherServiceTest {

    @Autowired
    private VoucherService voucherService;

    @Autowired
    private CampaignRepository campaignRepository;

    @Test
    void redeemActiveVoucherSucceeds() {
        RedeemResponse res = voucherService.redeem("RAYA-0001", "user-1");
        assertEquals("OK", res.getResult());
    }

    @Test
    void redeemAlreadyRedeemedVoucherFails() {
        RedeemResponse res = voucherService.redeem("RAYA-0004", "user-2");
        assertEquals("FAILED", res.getResult());
    }

    @Test
    void redeemUnknownCodeFails() {
        RedeemResponse res = voucherService.redeem("NOPE-9999", "user-3");
        assertEquals("FAILED", res.getResult());
    }

    @Test
    void existingCampaignsDefaultToLimitOfTwo() {
        assertEquals(2, campaignRepository.findById(1L).get().getMaxRedemptionsPerUser());
        assertEquals(2, campaignRepository.findById(2L).get().getMaxRedemptionsPerUser());
    }

    @Test
    void userBeyondLimitIsRejectedWithReason() {
        // user-99 has two seeded redemptions in campaign 1, but RAYA-0005 was voided,
        // so only one counts: one more redemption is allowed, the next is rejected.
        assertEquals("OK", voucherService.redeem("RAYA-0002", "user-99").getResult());

        RedeemResponse res = voucherService.redeem("RAYA-0003", "user-99");
        assertEquals("FAILED", res.getResult());
        assertTrue(res.getMessage().contains("redemption limit"), res.getMessage());
    }

    @Test
    void rejectionDoesNotConsumeVoucherOrStock() {
        voucherService.redeem("RAYA-0002", "user-99");
        int stockBefore = campaignRepository.findById(1L).get().getRemainingStock();

        assertEquals("FAILED", voucherService.redeem("RAYA-0003", "user-99").getResult());

        assertEquals(stockBefore, campaignRepository.findById(1L).get().getRemainingStock());
        // RAYA-0003 is still redeemable by someone else
        assertEquals("OK", voucherService.redeem("RAYA-0003", "user-4").getResult());
    }

    @Test
    void limitIsPerCampaign() {
        voucherService.redeem("RAYA-0002", "user-99"); // user-99 now at limit in campaign 1
        assertEquals("OK", voucherService.redeem("MRDK-0001", "user-99").getResult());
    }

    @Test
    void limitIsConfigurablePerCampaign() {
        Campaign nova = campaignRepository.findById(2L).get();
        nova.setMaxRedemptionsPerUser(1);
        campaignRepository.saveAndFlush(nova);

        assertEquals("OK", voucherService.redeem("MRDK-0001", "user-5").getResult());
        assertEquals("FAILED", voucherService.redeem("MRDK-0002", "user-5").getResult());
    }
}
