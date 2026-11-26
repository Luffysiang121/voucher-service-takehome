package com.prizm.campaign.repository;

import com.prizm.campaign.model.Redemption;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface RedemptionRepository extends JpaRepository<Redemption, Long> {

    List<Redemption> findByVoucherId(Long voucherId);

    List<Redemption> findByCampaignId(Long campaignId);

    /**
     * Redemptions by this user in this campaign that still count towards their limit:
     * a redemption whose voucher has since been voided gives the slot back.
     */
    @Query("select count(r) from Redemption r join Voucher v on v.id = r.voucherId "
            + "where r.campaignId = :campaignId and r.userId = :userId and v.status <> 'VOID'")
    long countCountedRedemptions(@Param("campaignId") Long campaignId,
                                 @Param("userId") String userId);
}
