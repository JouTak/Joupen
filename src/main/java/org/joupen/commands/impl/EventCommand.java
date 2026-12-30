package org.joupen.commands.impl;

import org.joupen.commands.BuildContext;
import org.joupen.commands.CommandAlias;
import org.joupen.commands.OperationArguments;
import org.joupen.commands.OperationCommand;
import org.joupen.domain.GlobalAccessWindow;
import org.joupen.domain.OperationException;
import org.joupen.service.GlobalAccessWindowService;
import org.joupen.utils.TimeUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@CommandAlias(
        name = "event",
        minArgs = 1,
        maxArgs = Integer.MAX_VALUE,
        usage = "/joupen event <open <start> <end> [reason] | status | close [reason]>",
        permission = "joupen.admin"
)
public class EventCommand extends OperationCommand {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final GlobalAccessWindowService windowService;

    public EventCommand(BuildContext context) {
        super(context);
        this.windowService = context.getGlobalAccessWindowService();
    }

    @Override
    protected void run(OperationArguments args) {
        if (windowService == null) {
            throw new IllegalStateException("GlobalAccessWindowService is not configured");
        }
        String action = args.get(0).toLowerCase(Locale.ROOT);
        switch (action) {
            case "open" -> handleOpen(args);
            case "status" -> handleStatus(args);
            case "close" -> handleClose(args);
            default -> throw new OperationException("invalid-arguments");
        }
    }

    private void handleOpen(OperationArguments args) {
        List<String> values = args.values();
        if (values.size() < 3) {
            throw new OperationException("invalid-arguments");
        }
        LocalDateTime now = windowService.now();
        LocalDateTime startsAt = TimeUtils.parseWindowBound(values.get(1), now, true);
        LocalDateTime endsAt = TimeUtils.parseWindowBound(values.get(2), startsAt, false);
        String reason = joinFrom(values, 3);

        GlobalAccessWindow opened = windowService.open(startsAt, endsAt, reason, sender.getName());
        GlobalAccessWindow.Status status = opened.statusAt(windowService.now());

        Map<String, Object> placeholders = basePlaceholders(opened);
        placeholders.put("status", status == GlobalAccessWindow.Status.ACTIVE ? "активно" : "запланировано");
        reply("event-opened", placeholders);
    }

    private void handleStatus(OperationArguments args) {
        if (args.values().size() != 1) {
            throw new OperationException("invalid-arguments");
        }
        LocalDateTime now = windowService.now();
        Optional<GlobalAccessWindow> current = windowService.getCurrentWindow(now);
        if (current.isEmpty()) {
            reply("event-status-none", Map.of());
            return;
        }
        GlobalAccessWindow window = current.get();
        GlobalAccessWindow.Status status = window.statusAt(now);
        Map<String, Object> placeholders = basePlaceholders(window);
        if (status == GlobalAccessWindow.Status.ACTIVE) {
            placeholders.put("remaining", formatRemaining(now, window.getEndsAt()));
            reply("event-status-active", placeholders);
        } else {
            placeholders.put("remaining", formatRemaining(now, window.getStartsAt()));
            reply("event-status-scheduled", placeholders);
        }
    }

    private void handleClose(OperationArguments args) {
        String reason = joinFrom(args.values(), 1);
        GlobalAccessWindow closed = windowService.close(reason, sender.getName());

        Map<String, Object> placeholders = basePlaceholders(closed);
        placeholders.put("closedAt", closed.getClosedAt().format(FMT));
        placeholders.put("reason", display(closed.getCloseReason()));
        reply("event-closed", placeholders);
    }

    private Map<String, Object> basePlaceholders(GlobalAccessWindow window) {
        Map<String, Object> values = new HashMap<>();
        values.put("id", window.getId());
        values.put("from", window.getStartsAt().format(FMT));
        values.put("until", window.getEndsAt().format(FMT));
        values.put("initiator", display(window.getCreatedBy()));
        values.put("reason", display(window.getReason()));
        return values;
    }

    private String formatRemaining(LocalDateTime from, LocalDateTime to) {
        Duration duration = Duration.between(from, to);
        if (duration.isNegative() || duration.toMinutes() == 0) {
            return "< 1 мин";
        }
        String formatted = TimeUtils.formatDurationReadable(duration);
        return formatted.isEmpty() ? "< 1 мин" : formatted;
    }

    private String joinFrom(List<String> values, int index) {
        if (index >= values.size()) return null;
        String joined = String.join(" ", values.subList(index, values.size())).trim();
        return joined.isEmpty() ? null : joined;
    }

    private String display(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
