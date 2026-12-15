package com.crispprep.reviews.service;

import com.crispprep.reviews.entity.User;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Paid e-books are rated and reviewed like PDFs (slug "ebook-<book id>"), but only by people who bought them,
 * so every star and review on a paid book comes from a real buyer.
 */
@Component
public class EbookGate {

    public static final String PREFIX = "ebook-";

    private final ShopCatalog catalog;
    private final ShopService shop;

    public EbookGate(ShopCatalog catalog, ShopService shop) {
        this.catalog = catalog;
        this.shop = shop;
    }

    public static boolean isEbook(String slug) { return slug != null && slug.startsWith(PREFIX); }

    public boolean bought(String slug, User user) {
        if (!isEbook(slug)) return true;
        if (user.getRole() == User.Role.ADMIN) return true;
        String id = slug.substring(PREFIX.length());
        if (shop.paidOrders(user.getId()).stream().anyMatch(o -> id.equals(o.getProductId()))) return true;
        return catalog.book(id).map(b -> shop.ownsAll(user.getId(), b)).orElse(false);
    }

    /** Throws 403 when a non-buyer tries to rate or review a paid e-book. */
    public void check(String slug, User user) {
        if (!bought(slug, user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only buyers can rate and review this e-book.");
        }
    }
}
