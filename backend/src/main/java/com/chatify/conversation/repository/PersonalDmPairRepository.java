package com.chatify.conversation.repository;

import com.chatify.conversation.entity.PersonalDmPair;
import com.chatify.conversation.entity.PersonalDmPairId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PersonalDmPairRepository extends JpaRepository<PersonalDmPair, PersonalDmPairId> {
}
