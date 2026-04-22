package com.chatify.user;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.room.RoomService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock UserRepository userRepository;
    @Mock RoomService roomService;
    @Mock ConversationParticipantRepository participantRepository;

    @InjectMocks UserService service;

    private AppUserPrincipal me;

    @BeforeEach
    void setUp() {
        me = new AppUserPrincipal(UUID.randomUUID(), "alice");
    }

    @Test
    void deleteMyAccountDeletesEveryOwnedRoomAndThenTheUser() {
        UUID r1 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        when(participantRepository.findOwnedConversationIdsByUserId(me.id()))
                .thenReturn(List.of(r1, r2));

        service.deleteMyAccount(me);

        verify(roomService).deleteRoom(me, r1);
        verify(roomService).deleteRoom(me, r2);
        verify(userRepository).deleteById(me.id());
        verifyNoMoreInteractions(roomService, userRepository);
    }

    @Test
    void deleteMyAccountWithNoOwnedRoomsStillDeletesUser() {
        when(participantRepository.findOwnedConversationIdsByUserId(me.id()))
                .thenReturn(List.of());

        service.deleteMyAccount(me);

        verifyNoInteractions(roomService);
        verify(userRepository).deleteById(me.id());
    }
}
