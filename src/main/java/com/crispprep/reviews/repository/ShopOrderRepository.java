package com.crispprep.reviews.repository;

import com.crispprep.reviews.entity.ShopOrder;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ShopOrderRepository extends JpaRepository<ShopOrder, Long> {
    Optional<ShopOrder> findByRzpOrderId(String rzpOrderId);
    Optional<ShopOrder> findFirstByRzpPaymentId(String rzpPaymentId);
    boolean existsByReceipt(String receipt);
    Optional<ShopOrder> findByReceipt(String receipt);
    List<ShopOrder> findByUserIdAndStatusOrderByPaidAtAsc(Long userId, ShopOrder.Status status);
    List<ShopOrder> findAllByOrderByCreatedAtDesc(Pageable page);

    interface ProductSales { String getProductId(); long getN(); Long getPaise(); }
    @Query("SELECT o.productId AS productId, COUNT(o) AS n, SUM(o.amountPaise) AS paise FROM ShopOrder o WHERE o.status = com.crispprep.reviews.entity.ShopOrder.Status.PAID GROUP BY o.productId")
    List<ProductSales> salesByProduct();

    @Query("SELECT COUNT(o) FROM ShopOrder o WHERE o.status = com.crispprep.reviews.entity.ShopOrder.Status.PAID AND o.paidAt >= :since")
    long paidSince(Instant since);

    @Query("SELECT COALESCE(SUM(o.amountPaise), 0) FROM ShopOrder o WHERE o.status = com.crispprep.reviews.entity.ShopOrder.Status.PAID AND o.paidAt >= :since")
    long paiseSince(Instant since);

    /** Claims the right to send the confirmation email: 1 for the first caller (checkout or webhook), 0 after that. */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE ShopOrder o SET o.paidMailAt = :now WHERE o.id = :id AND o.paidMailAt IS NULL AND o.status = com.crispprep.reviews.entity.ShopOrder.Status.PAID")
    int claimPaidMail(Long id, Instant now);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE ShopOrder o SET o.refundMailAt = :now WHERE o.id = :id AND o.refundMailAt IS NULL AND o.status = com.crispprep.reviews.entity.ShopOrder.Status.REFUNDED")
    int claimRefundMail(Long id, Instant now);
}
