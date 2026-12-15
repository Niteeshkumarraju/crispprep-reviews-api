package com.crispprep.reviews.controller;

import com.crispprep.reviews.entity.MockAttempt;
import com.crispprep.reviews.entity.MockTest;
import com.crispprep.reviews.entity.User;
import com.crispprep.reviews.repository.MockAttemptRepository;
import com.crispprep.reviews.repository.MockTestRepository;
import com.crispprep.reviews.service.CurrentUser;
import com.crispprep.reviews.service.MockService;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/** Online mock tests for e-book buyers: list (public), start/resume, autosave, submit, result + rank. */
@RestController
@RequestMapping("/api/mocks")
public class MockController {

    public record Answers(@NotNull @Size(max = MockService.MAX_QUESTIONS) List<Integer> answers, @Size(max = MockService.MAX_QUESTIONS) String marked) { }

    private final MockService mocks;
    private final MockTestRepository tests;
    private final MockAttemptRepository attempts;
    private final CurrentUser currentUser;

    public MockController(MockService mocks, MockTestRepository tests, MockAttemptRepository attempts, CurrentUser currentUser) {
        this.mocks = mocks;
        this.tests = tests;
        this.attempts = attempts;
        this.currentUser = currentUser;
    }

    /** Public list of the paid online mocks. With a token: whether you can take each, a running sitting, your ranked result. */
    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal Jwt jwt) {
        User u = jwt == null ? null : currentUser.from(jwt);
        List<Map<String, Object>> out = new ArrayList<>();
        for (MockTestRepository.Info t : tests.listInfo()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.getId()); m.put("title", t.getTitle()); m.put("product", t.getProductId());
            m.put("minutes", t.getMinutes()); m.put("questions", t.getQuestionCount()); m.put("negative", t.getNegative());
            m.put("takers", attempts.countByMockIdAndRankedTrue(t.getId()));
            if (u != null) {
                m.put("unlocked", mocks.canTake(u, t.getProductId()));
                attempts.findFirstByUserIdAndMockIdAndSubmittedAtIsNullOrderByStartedAtDesc(u.getId(), t.getId())
                        .ifPresent(a -> m.put("runningUntil", a.getEndsAt().toEpochMilli()));
                attempts.findFirstByUserIdAndMockIdAndRankedTrue(u.getId(), t.getId()).ifPresent(a -> {
                    m.put("score", a.getScoreMilli() / 1000.0);
                    m.put("rank", attempts.countAhead(t.getId(), a.getScoreMilli(), a.getSeconds()) + 1);
                });
            }
            out.add(m);
        }
        return out;
    }

    @PostMapping("/{id}/start")
    public Map<String, Object> start(@PathVariable String id, @AuthenticationPrincipal Jwt jwt) {
        User u = currentUser.from(jwt);
        MockTest t = mocks.test(id);
        MockAttempt a = mocks.start(u, t);
        return mocks.sitting(a, mocks.paper(t));
    }

    @PutMapping("/{id}/answers")
    public Map<String, Object> save(@PathVariable String id, @RequestBody @jakarta.validation.Valid Answers body, @AuthenticationPrincipal Jwt jwt) {
        User u = currentUser.from(jwt);
        MockAttempt a = mocks.save(u, mocks.test(id), body.answers(), body.marked());
        return Map.of("saved", true, "endsAt", a.getEndsAt().toEpochMilli());
    }

    @PostMapping("/{id}/submit")
    public Map<String, Object> submit(@PathVariable String id, @RequestBody @jakarta.validation.Valid Answers body, @AuthenticationPrincipal Jwt jwt) {
        User u = currentUser.from(jwt);
        MockTest t = mocks.test(id);
        MockAttempt a = mocks.submit(u, t, body.answers());
        return mocks.result(a, mocks.paper(t));
    }

    /** Your latest submitted result (with the answer review). ?ranked=1 shows your first, ranked attempt instead. */
    @GetMapping("/{id}/result")
    public Map<String, Object> result(@PathVariable String id, @RequestParam(defaultValue = "0") int ranked, @AuthenticationPrincipal Jwt jwt) {
        User u = currentUser.from(jwt);
        MockTest t = mocks.test(id);
        if (!mocks.canTake(u, t.getProductId())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Buy the e-book to unlock this mock test.");
        Optional<MockAttempt> a = ranked == 1
                ? attempts.findFirstByUserIdAndMockIdAndRankedTrue(u.getId(), id)
                : attempts.findFirstByUserIdAndMockIdAndSubmittedAtIsNotNullOrderBySubmittedAtDesc(u.getId(), id);
        return mocks.result(a.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "You have not submitted this test yet.")), mocks.paper(t));
    }
}
