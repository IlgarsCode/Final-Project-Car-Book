package com.example.demo.config;

import com.example.demo.repository.BlogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * On startup, links legacy blog rows (author email only, no authorId) to their user,
 * so that "Mənim bloqlarım" and blog deletion can rely on authorId alone. Safe to run on every start.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LegacyBlogAuthorBackfill implements ApplicationRunner {

    private final BlogRepository blogRepository;

    @Override
    public void run(ApplicationArguments args) {
        int updated = blogRepository.assignMissingAuthorIds();
        if (updated > 0) {
            log.info("Legacy blogs linked to their authors by email: {}", updated);
        }
    }
}
