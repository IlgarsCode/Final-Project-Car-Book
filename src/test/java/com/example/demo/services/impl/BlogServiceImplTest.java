package com.example.demo.services.impl;

import com.example.demo.model.Blog;
import com.example.demo.model.User;
import com.example.demo.repository.BlogCommentRepository;
import com.example.demo.repository.BlogRepository;
import com.example.demo.repository.TagRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.services.storage.FileStorageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BlogServiceImplTest {

    @Mock BlogRepository blogRepository;
    @Mock BlogCommentRepository blogCommentRepository;
    @Mock FileStorageService fileStorageService;
    @Mock TagRepository tagRepository;
    @Mock UserRepository userRepository;

    @InjectMocks BlogServiceImpl service;

    @Test
    void myBlogsAreLookedUpByUserIdNotByTheStoredAuthorEmail() {
        User me = new User();
        me.setId(5L);
        me.setEmail("new@carbook.test");
        me.setFullName("Me");
        Blog blog = new Blog();
        blog.setId(1L);
        blog.setTitle("Written before the email change");
        blog.setAuthor("old@carbook.test");   // stale email stored at creation time
        blog.setAuthorId(5L);

        when(userRepository.findByEmailIgnoreCase("new@carbook.test")).thenReturn(Optional.of(me));
        when(blogRepository.findAllByAuthorIdOrderByCreatedAtDesc(5L, PageRequest.of(0, 9)))
                .thenReturn(new PageImpl<>(List.of(blog), PageRequest.of(0, 9), 1));
        when(userRepository.findAllById(java.util.Set.of(5L))).thenReturn(List.of(me));   // authors are batch-loaded

        var page = service.getMyBlogs("new@carbook.test", 0, 9);

        assertThat(page.getContent()).singleElement()
                .satisfies(dto -> {
                    assertThat(dto.getTitle()).isEqualTo("Written before the email change");
                    assertThat(dto.getAuthorName()).isEqualTo("Me");
                });
    }

    @Test
    void unknownUserIsRejected() {
        when(userRepository.findByEmailIgnoreCase("ghost@carbook.test")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getMyBlogs("ghost@carbook.test", 0, 9))
                .isInstanceOf(ResponseStatusException.class);
        verify(blogRepository, never()).findAllByAuthorIdOrderByCreatedAtDesc(any(), any());
    }
}
