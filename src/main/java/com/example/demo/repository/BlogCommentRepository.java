package com.example.demo.repository;

import org.springframework.data.jpa.repository.Modifying;
import com.example.demo.model.BlogComment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BlogCommentRepository extends JpaRepository<BlogComment, Long> {

    List<BlogComment> findAllByBlog_IdAndIsActiveTrueAndParentIsNullOrderByCreatedAtDesc(Long blogId);

    List<BlogComment> findAllByBlog_IdAndIsActiveTrueOrderByCreatedAtAsc(Long blogId);

    long countByBlog_IdAndIsActiveTrue(Long blogId);

    Optional<BlogComment> findByIdAndBlog_IdAndIsActiveTrue(Long id, Long blogId);

    //  ADMIN SEARCH (FULL FILTER)
    @Query("""
        select c
        from BlogComment c
        join c.blog b
        where (:blogId is null or b.id = :blogId)
          and (:active is null or c.isActive = :active)
          and (:rootOnly = false or c.parent is null)
          and (
            :q is null or :q = '' or
            lower(c.fullName) like lower(concat('%', :q, '%')) or
            lower(c.email) like lower(concat('%', :q, '%')) or
            lower(c.message) like lower(concat('%', :q, '%')) or
            lower(b.title) like lower(concat('%', :q, '%'))
          )
        """)
    Page<BlogComment> adminSearch(@Param("q") String q,
                                  @Param("blogId") Long blogId,
                                  @Param("active") Boolean active,
                                  @Param("rootOnly") boolean rootOnly,
                                  Pageable pageable);

    /** Deletes all comments and replies of a blog in one statement (self-references are checked at statement end). */
    @Modifying
    @Query("delete from BlogComment c where c.blog.id = :blogId")
    int deleteAllByBlogId(@Param("blogId") Long blogId);

    /** Active comment counts for several blogs in one query (blog lists). */
    @Query("""
        select c.blog.id as blogId, count(c) as cnt
        from BlogComment c
        where c.isActive = true and c.blog.id in :blogIds
        group by c.blog.id
    """)
    List<BlogCountView> countActiveByBlogIds(@Param("blogIds") java.util.Collection<Long> blogIds);

    interface BlogCountView {
        Long getBlogId();
        long getCnt();
    }
}
