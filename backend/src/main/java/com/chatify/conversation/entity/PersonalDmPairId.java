package com.chatify.conversation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.util.UUID;

@Embeddable
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class PersonalDmPairId implements Serializable {

    @Column(name = "user_low_id", nullable = false)
    private UUID userLowId;

    @Column(name = "user_high_id", nullable = false)
    private UUID userHighId;

    /**
     * Orders the pair to match Postgres UUID ordering (byte-wise). Java's
     * UUID.compareTo treats most/least significant bits as signed longs, which
     * disagrees with Postgres for UUIDs whose MSB has the top bit set.
     * String comparison on the canonical lowercase hex form matches Postgres.
     */
    public static PersonalDmPairId ordered(UUID a, UUID b) {
        return a.toString().compareTo(b.toString()) < 0
                ? new PersonalDmPairId(a, b)
                : new PersonalDmPairId(b, a);
    }
}
