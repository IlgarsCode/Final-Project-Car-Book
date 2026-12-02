package com.example.demo.repository;

import com.example.demo.model.Cart;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CartRepository extends JpaRepository<Cart, Long>, JpaSpecificationExecutor<Cart> {

    Optional<Cart> findByUser_Id(Long userId);

    /** Cart row lock (FOR NO KEY UPDATE) to serialize modifications of one user's cart. */
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Cart c where c.id = :id")
    Optional<Cart> findByIdForUpdate(@Param("id") Long id);

    /** Creates the user's cart unless it already exists (PostgreSQL ON CONFLICT on the unique user_id). */
    @Modifying
    @Query(value = """
        insert into carts (user_id, created_at, updated_at)
        values (:userId, :now, :now)
        on conflict (user_id) do nothing
    """, nativeQuery = true)
    int insertIfAbsent(@Param("userId") Long userId, @Param("now") java.time.LocalDateTime now);

    @Query("""
        select distinct c
        from Cart c
        left join fetch c.items i
        left join fetch i.car
        left join fetch c.user
        where c.id = :id
    """)
    Optional<Cart> findWithItemsById(@Param("id") Long id);
}