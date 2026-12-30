package commands;

import be.seeseemelk.mockbukkit.MockBukkit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.joupen.commands.BuildContext;
import org.joupen.commands.JoupenCommandFactory;
import org.joupen.messaging.Messaging;
import org.joupen.messaging.Recipient;
import org.joupen.messaging.channels.MessageChannel;
import org.joupen.repository.impl.GlobalAccessWindowRepositoryInMemoryImpl;
import org.joupen.service.GlobalAccessWindowService;
import org.joupen.utils.OperationMessages;
import org.joupen.utils.ReflectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EventCommandTest {
    private GlobalAccessWindowRepositoryInMemoryImpl repo;
    private GlobalAccessWindowService windowService;
    private CommandSender sender;
    private final List<String> inbox = new ArrayList<>();

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        ReflectionUtils.init();
        OperationMessages.configure(Map.of());
        repo = new GlobalAccessWindowRepositoryInMemoryImpl();
        windowService = new GlobalAccessWindowService(repo,
                Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneOffset.UTC));
        sender = mock(CommandSender.class);
        when(sender.getName()).thenReturn("Admin");
        when(sender.hasPermission("joupen.admin")).thenReturn(true);
        Messaging.registerChannel(new MessageChannel() {
            public String id() { return "chat"; }
            public void send(Recipient recipient, Component message) {
                inbox.add(PlainTextComponentSerializer.plainText().serialize(message));
            }
        });
    }

    @AfterEach
    void tearDown() {
        OperationMessages.configure(Map.of());
        MockBukkit.unmock();
    }

    @Test
    void openStatusAndCloseWorkWithShortcuts() {
        execute("event", "status");
        assertTrue(lastMessage().contains("не активно"));

        execute("event", "open", "now", "3d", "Новогодний", "ивент");
        assertTrue(lastMessage().contains("активно"));
        assertTrue(lastMessage().contains("Новогодний ивент"));
        assertTrue(windowService.isActive(LocalDateTime.of(2026, 12, 30, 12, 0)));

        execute("event", "status");
        assertTrue(lastMessage().contains("активно"));
        assertTrue(lastMessage().contains("30.12.2026 12:00"));
        assertTrue(lastMessage().contains("02.01.2027 12:00"));

        execute("event", "close", "Завершили раньше");
        assertTrue(lastMessage().contains("закрыто досрочно"));
        assertTrue(lastMessage().contains("Завершили раньше"));
        assertFalse(windowService.isActive(LocalDateTime.of(2026, 12, 30, 12, 0)));

        execute("event", "status");
        assertTrue(lastMessage().contains("не активно"));
    }

    @Test
    void scheduledWindowCanBeOpenedWithExplicitDates() {
        execute("event", "open", "31.12.2026_18:00", "02.01.2027_18:00", "Праздник");
        assertTrue(lastMessage().contains("запланировано"));
        assertTrue(lastMessage().contains("31.12.2026 18:00"));
        assertTrue(lastMessage().contains("02.01.2027 18:00"));

        execute("event", "status");
        assertTrue(lastMessage().contains("запланировано"));
    }

    @Test
    void rejectsNonExistentCalendarDates() {
        execute("event", "open", "31.02.2027_18:00", "2d");
        assertTrue(lastMessage().contains("Проверь аргументы"));
        assertTrue(repo.findLatest().isEmpty());
    }

    @Test
    void requiresAdminPermission() {
        when(sender.hasPermission("joupen.admin")).thenReturn(false);
        execute("event", "open", "now", "1d");
        assertTrue(lastMessage().contains("permission"));
        assertTrue(repo.findLatest().isEmpty());
    }

    private void execute(String... args) {
        new JoupenCommandFactory().build(BuildContext.builder()
                .sender(sender)
                .label("joupen")
                .commandArgsWithName(args)
                .globalAccessWindowService(windowService)
                .build()).execute();
    }

    private String lastMessage() {
        return inbox.get(inbox.size() - 1);
    }
}
