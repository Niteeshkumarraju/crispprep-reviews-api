package com.crispprep.reviews.controller;

import com.crispprep.reviews.entity.AdminAction;
import com.crispprep.reviews.entity.MockTest;
import com.crispprep.reviews.entity.User;
import com.crispprep.reviews.repository.AdminActionRepository;
import com.crispprep.reviews.repository.MockAttemptRepository;
import com.crispprep.reviews.repository.MockTestRepository;
import com.crispprep.reviews.service.AdminGuard;
import com.crispprep.reviews.service.MockService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.*;

/** Admin: upload an online mock test (a JSON file, kept only in the database) and see how many took it. */
@RestController
@RequestMapping("/api/admin/mocks")
public class AdminMockController {

    private final AdminGuard guard;
    private final MockTestRepository tests;
    private final MockAttemptRepository attempts;
    private final AdminActionRepository actions;

    public AdminMockController(AdminGuard guard, MockTestRepository tests, MockAttemptRepository attempts, AdminActionRepository actions) {
        this.guard = guard;
        this.tests = tests;
        this.attempts = attempts;
        this.actions = actions;
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal Jwt jwt) {
        guard.require(jwt);
        List<Map<String, Object>> out = new ArrayList<>();
        for (MockTestRepository.Info t : tests.listInfo()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.getId()); m.put("title", t.getTitle()); m.put("product", t.getProductId());
            m.put("questions", t.getQuestionCount()); m.put("minutes", t.getMinutes()); m.put("updatedAt", t.getUpdatedAt().toEpochMilli());
            m.put("takers", attempts.countByMockIdAndRankedTrue(t.getId())); m.put("attempts", attempts.countByMockId(t.getId()));
            out.add(m);
        }
        return out;
    }

    @PostMapping
    @Transactional
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file, @AuthenticationPrincipal Jwt jwt) throws IOException {
        User admin = guard.require(jwt);
        byte[] data = file.getBytes();
        if (data.length > 1_500_000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That file is too large for a mock test.");
        MockService.Paper p = MockService.parse(data);
        MockTest t = tests.findById(p.id()).orElseGet(() -> new MockTest(p.id()));
        t.replace(p.title(), p.product(), p.minutes(), p.negative(), p.questions().size(), data);
        tests.save(t);
        actions.save(new AdminAction(admin.getId(), null, "uploaded mock test " + p.id() + " (" + p.questions().size() + " questions)"));
        return Map.of("id", p.id(), "title", p.title(), "questions", p.questions().size());
    }
}
