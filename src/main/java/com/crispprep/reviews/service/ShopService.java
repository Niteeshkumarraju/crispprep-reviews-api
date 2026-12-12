package com.crispprep.reviews.service;

import com.crispprep.reviews.entity.ShopOrder;
import com.crispprep.reviews.repository.ShopOrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Who owns what: a paid order unlocks every file of its book (the full course unlocks all of them). */
@Service
public class ShopService {

    private final ShopOrderRepository orders;
    private final ShopCatalog catalog;
    private final SecureRandom rnd = new SecureRandom();

    public ShopService(ShopOrderRepository orders, ShopCatalog catalog) {
        this.orders = orders;
        this.catalog = catalog;
    }

    public List<ShopOrder> paidOrders(Long userId) {
        return orders.findByUserIdAndStatusOrderByPaidAtAsc(userId, ShopOrder.Status.PAID);
    }

    /** file key -> the first paid order that unlocked it. */
    public Map<String, ShopOrder> ownedFiles(Long userId) {
        Map<String, ShopOrder> m = new LinkedHashMap<>();
        for (ShopOrder o : paidOrders(userId)) {
            catalog.book(o.getProductId()).ifPresent(b -> b.fileKeys().forEach(k -> m.putIfAbsent(k, o)));
        }
        return m;
    }

    public boolean ownsAll(Long userId, ShopCatalog.Book book) {
        Set<String> owned = ownedFiles(userId).keySet();
        List<String> keys = book.fileKeys();
        return !keys.isEmpty() && owned.containsAll(keys);
    }

    public String newReceipt() {
        String abc = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
        String day = LocalDate.now(StreakService.IST).format(DateTimeFormatter.ofPattern("yyMMdd"));
        for (int i = 0; i < 20; i++) {
            StringBuilder sb = new StringBuilder("CP-").append(day).append('-');
            for (int k = 0; k < 5; k++) sb.append(abc.charAt(rnd.nextInt(abc.length())));
            if (!orders.existsByReceipt(sb.toString())) return sb.toString();
        }
        throw new IllegalStateException("could not make a receipt number");
    }

    /** Marks the Razorpay order paid (from checkout or the webhook, whichever comes first). */
    @Transactional
    public Optional<ShopOrder> markPaid(String rzpOrderId, String paymentId) {
        Optional<ShopOrder> o = orders.findByRzpOrderId(rzpOrderId);
        o.ifPresent(x -> { if (x.markPaid(paymentId)) orders.save(x); });
        return o;
    }
}
