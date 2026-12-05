package br.com.agenteslocal.model;

import br.com.agenteslocal.codex.CodexQueueQuota;
import br.com.agenteslocal.codex.CodexSpeed;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class WorkspaceData {
    public CodexQueueQuota codexQueueQuota = new CodexQueueQuota();
    public List<Project> projects = new ArrayList<>();
    public String activeProjectId = "";
    public String codexPath = "";
    public boolean reduceAnimations = false;
    public boolean miniPlayerEnabled = true;
    public boolean sidebarCollapsed = false;
    public boolean fileAutoSave = false;
    public String fileEditorFont = "";
    public double fileExplorerWidth = 382;
    public boolean legacySampleAgentsRemoved;

    public void normalize() {
        if (codexQueueQuota == null) codexQueueQuota = new CodexQueueQuota();
        if (projects == null) projects = new ArrayList<>();
        if (activeProjectId == null) activeProjectId = "";
        if (codexPath == null) codexPath = "";
        if (fileEditorFont == null) fileEditorFont = "";
        for (Project project : projects) project.normalize();
    }

    public Project activeProject() {
        return projects.stream().filter(p -> p.id.equals(activeProjectId)).findFirst().orElse(null);
    }

    public static String id() {
        return UUID.randomUUID().toString();
    }

    public static String now() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
    }

    public static final class Project {
        public String id = WorkspaceData.id();
        public String name = "";
        public String description = "";
        public String folder = "";
        public String gitFolder = "";
        public List<Agent> agents = new ArrayList<>();
        public String defaultAgentId = "";
        /** Kept only to migrate projects saved before conversations were separated. */
        public List<ChatMessage> messages = new ArrayList<>();
        public List<ChatThread> chats = new ArrayList<>();
        public String activeChatId = "";
        public String fileChatId = "";
        public List<Task> tasks = new ArrayList<>();
        /** Legacy board data, migrated into boards on load. */
        public List<BoardColumn> boardColumns = new ArrayList<>();
        public List<BoardCard> boardCards = new ArrayList<>();
        public List<BoardSpace> boards = new ArrayList<>();
        public List<JiraBoardLink> jiraBoards = new ArrayList<>();
        public List<CalendarEvent> calendarEvents = new ArrayList<>();
        public boolean googleCalendarEnabled;
        public boolean microsoftCalendarEnabled;
        public String activeBoardId = "";
        public List<ScheduledMessage> scheduledMessages = new ArrayList<>();
        public List<Approval> approvals = new ArrayList<>();
        public List<KnowledgeFile> knowledge = new ArrayList<>();
        public List<McpServer> mcps = new ArrayList<>();
        public String writePolicy = "aprovar";

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (name == null) name = "";
            if (description == null) description = "";
            if (folder == null) folder = "";
            if (gitFolder == null) gitFolder = "";
            if (agents == null) agents = new ArrayList<>();
            if (defaultAgentId == null) defaultAgentId = "";
            if (messages == null) messages = new ArrayList<>();
            if (chats == null) chats = new ArrayList<>();
            if (activeChatId == null) activeChatId = "";
            if (fileChatId == null) fileChatId = "";
            if (tasks == null) tasks = new ArrayList<>();
            if (boardColumns == null) boardColumns = new ArrayList<>();
            if (boardCards == null) boardCards = new ArrayList<>();
            if (boards == null) boards = new ArrayList<>();
            if (jiraBoards == null) jiraBoards = new ArrayList<>();
            if (calendarEvents == null) calendarEvents = new ArrayList<>();
            if (activeBoardId == null) activeBoardId = "";
            boards.removeIf(board -> board == null);
            jiraBoards.removeIf(link -> link == null);
            if (boards.isEmpty()) {
                BoardSpace originalBoard = new BoardSpace();
                originalBoard.name = "Quadro principal";
                originalBoard.columns = boardColumns;
                originalBoard.cards = boardCards;
                boards.add(originalBoard);
            }
            boardColumns = new ArrayList<>();
            boardCards = new ArrayList<>();
            boards.forEach(BoardSpace::normalize);
            jiraBoards.forEach(JiraBoardLink::normalize);
            calendarEvents.removeIf(event -> event == null);
            calendarEvents.forEach(CalendarEvent::normalize);
            if (boards.stream().noneMatch(board -> board.id.equals(activeBoardId))
                    && jiraBoards.stream().noneMatch(board -> board.id.equals(activeBoardId)))
                activeBoardId = boards.getFirst().id;
            if (scheduledMessages == null) scheduledMessages = new ArrayList<>();
            scheduledMessages.forEach(ScheduledMessage::normalize);
            if (approvals == null) approvals = new ArrayList<>();
            if (knowledge == null) knowledge = new ArrayList<>();
            if (mcps == null) mcps = new ArrayList<>();
            if (!List.of("aprovar", "permitir", "bloquear").contains(writePolicy)) writePolicy = "aprovar";
            for (KnowledgeFile file : knowledge) file.normalize();
            for (McpServer server : mcps) server.normalize();
            for (Approval approval : approvals) approval.normalize();
            if (chats.isEmpty()) {
                ChatThread original = new ChatThread();
                original.name = "Chat principal";
                chats.add(original);
            }
            for (ChatThread chat : chats) chat.normalize();
            ChatThread original = chats.getFirst();
            if (!messages.isEmpty()) {
                for (ChatMessage message : messages) {
                    if (original.messages.stream().noneMatch(existing -> existing.id.equals(message.id)))
                        original.messages.add(message);
                }
                messages.clear();
            }
            if (chat(activeChatId) == null) activeChatId = original.id;
            for (Task task : tasks) {
                if (task.chatId == null || task.chatId.isBlank() || chat(task.chatId) == null)
                    task.chatId = original.id;
                if (task.delegatedFromMessageId == null) task.delegatedFromMessageId = "";
                if (task.followupAgentIds == null) task.followupAgentIds = new ArrayList<>();
                if (task.handoffPlan == null) task.handoffPlan = "";
            }
            for (int agentIndex = 0; agentIndex < agents.size(); agentIndex++) {
                Agent agent = agents.get(agentIndex);
                if (agent.color == null || !agent.color.matches("(?i)#[0-9a-f]{6}"))
                    agent.color = "#6c9ed6";
                if (agent.eyeColor == null || !agent.eyeColor.matches("(?i)#[0-9a-f]{6}"))
                    agent.eyeColor = "#14171b";
                if (agent.visualId == null || agent.visualId.isBlank())
                    agent.visualId = Agent.VISUAL_IDS.get(agentIndex % Agent.VISUAL_IDS.size());
                if (agent.animations == null) agent.animations = new AgentAnimations();
                if (agent.reasoningEffort == null || agent.reasoningEffort.isBlank()) agent.reasoningEffort = "Padrão";
                if (agent.codexSpeed == null) agent.codexSpeed = CodexSpeed.CODEX_DEFAULT;
                if (agent.chatSessions == null) agent.chatSessions = new HashMap<>();
                if (agent.sessionId != null && !agent.sessionId.isBlank()) {
                    agent.chatSessions.putIfAbsent(original.id, agent.sessionId);
                    agent.sessionId = "";
                }
            }
            ensureDefaultAgent();
        }

        public ChatThread activeChat() {
            if (chats == null || chats.isEmpty()) normalize();
            ChatThread selected = chat(activeChatId);
            return selected == null ? chats.getFirst() : selected;
        }

        public ChatThread chat(String chatId) {
            if (chatId == null) return null;
            return chats.stream().filter(chat -> chat.id.equals(chatId)).findFirst().orElse(null);
        }

        public ChatThread chatFor(Task task) {
            ChatThread selected = task == null ? null : chat(task.chatId);
            return selected == null ? activeChat() : selected;
        }

        public List<ChatMessage> allMessages() {
            return chats.stream().flatMap(chat -> chat.messages.stream()).toList();
        }

        public Agent agent(String agentId) {
            return agents.stream().filter(a -> a.id.equals(agentId)).findFirst().orElse(null);
        }

        public Agent defaultAgent() {
            Agent chosen = agent(defaultAgentId);
            return chosen != null ? chosen : agents.isEmpty() ? null : agents.getFirst();
        }

        public void ensureDefaultAgent() {
            Agent chosen = defaultAgent();
            defaultAgentId = chosen == null ? "" : chosen.id;
        }

        public Task task(String taskId) {
            return tasks.stream().filter(t -> t.id.equals(taskId)).findFirst().orElse(null);
        }

        public BoardSpace board(String boardId) {
            if (boardId == null) return null;
            return boards.stream().filter(board -> board.id.equals(boardId)).findFirst().orElse(null);
        }

        public BoardSpace activeLocalBoard() {
            BoardSpace selected = board(activeBoardId);
            return selected == null ? boards.getFirst() : selected;
        }

        public static Project create(String name, String description, String folder) {
            Project p = new Project();
            p.name = name.trim();
            p.description = description.trim();
            p.folder = folder.trim();
            p.normalize();
            return p;
        }
    }

    public static final class BoardColumn {
        public String id = WorkspaceData.id();
        public String title = "";

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (title == null) title = "";
        }
    }

    public static final class BoardSpace {
        public String id = WorkspaceData.id();
        public String name = "Novo quadro";
        public List<BoardColumn> columns = new ArrayList<>();
        public List<BoardCard> cards = new ArrayList<>();
        public boolean allowEmptyColumns;
        public boolean agentsCanMoveCards = true;

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (name == null || name.isBlank()) name = "Quadro";
            if (columns == null) columns = new ArrayList<>();
            if (cards == null) cards = new ArrayList<>();
            columns.removeIf(column -> column == null);
            cards.removeIf(card -> card == null);
            if (columns.isEmpty() && !allowEmptyColumns) {
                for (String title : List.of("A fazer", "Em andamento", "Concluído")) {
                    BoardColumn column = new BoardColumn();
                    column.title = title;
                    columns.add(column);
                }
            }
            columns.forEach(BoardColumn::normalize);
            cards.forEach(BoardCard::normalize);
            for (BoardCard card : cards) {
                if (columns.isEmpty()) break;
                if (columns.stream().noneMatch(column -> column.id.equals(card.columnId)))
                    card.columnId = columns.getFirst().id;
            }
        }
    }

    public static final class JiraBoardLink {
        public String id = WorkspaceData.id();
        public String cloudId = "";
        public String siteName = "";
        public String siteUrl = "";
        public long boardId;
        public String boardName = "";
        public String displayName = "";
        public String boardType = "";
        public boolean onlyMine = true;

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (cloudId == null) cloudId = "";
            if (siteName == null) siteName = "";
            if (siteUrl == null) siteUrl = "";
            if (boardName == null) boardName = "";
            if (displayName == null) displayName = "";
            if (boardType == null) boardType = "";
        }
    }

    public static final class BoardCard {
        public String id = WorkspaceData.id();
        public String columnId = "";
        public String title = "";
        public String description = "";
        public String descriptionHtml = "";
        public String startDate = "";
        public String dueDate = "";
        public List<BoardReminder> reminders = new ArrayList<>();
        public int position;
        public String createdAt = WorkspaceData.now();

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (columnId == null) columnId = "";
            if (title == null) title = "";
            if (description == null) description = "";
            if (descriptionHtml == null) descriptionHtml = "";
            if (startDate == null) startDate = "";
            if (dueDate == null) dueDate = "";
            if (reminders == null) reminders = new ArrayList<>();
            reminders.removeIf(reminder -> reminder == null);
            reminders.forEach(BoardReminder::normalize);
            if (createdAt == null) createdAt = WorkspaceData.now();
        }
    }

    public static final class BoardReminder {
        public String id = WorkspaceData.id();
        public String text = "";
        public long nextAt;
        public String repeat = "none";
        public boolean enabled = true;

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (text == null) text = "";
            if (!List.of("none", "daily", "weekly", "monthly").contains(repeat)) repeat = "none";
        }
    }

    public static final class CalendarEvent {
        public String id = WorkspaceData.id();
        public String title = "";
        public String description = "";
        public String location = "";
        public String start = "";
        public String end = "";
        public boolean allDay;
        public String recurrence = "";
        public String meetingUrl = "";
        public String eventUrl = "";
        public String dialIn = "";
        public String calendarName = "Maestro";
        public String provider = "maestro";
        public List<CalendarAttendee> attendees = new ArrayList<>();

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (title == null) title = "";
            if (description == null) description = "";
            if (location == null) location = "";
            if (start == null) start = "";
            if (end == null) end = "";
            if (recurrence == null) recurrence = "";
            if (meetingUrl == null) meetingUrl = "";
            if (eventUrl == null) eventUrl = "";
            if (dialIn == null) dialIn = "";
            if (calendarName == null) calendarName = "Maestro";
            if (provider == null) provider = "maestro";
            if (attendees == null) attendees = new ArrayList<>();
            attendees.removeIf(attendee -> attendee == null);
            attendees.forEach(CalendarAttendee::normalize);
        }
    }

    public static final class CalendarAttendee {
        public String name = "";
        public String email = "";
        public String status = "";
        public boolean organizer;

        public void normalize() {
            if (name == null) name = "";
            if (email == null) email = "";
            if (status == null) status = "";
        }
    }

    public static final class ChatThread {
        public static final String CODEX_ID = "__codex__";
        public String id = WorkspaceData.id();
        public String name = "Nova conversa";
        public String privateAgentId = "";
        public boolean codexChat;
        public boolean codexMayReadOtherChats = true;
        public boolean codexCanEditFiles;
        public String codexModel = "";
        public CodexSpeed codexSpeed = CodexSpeed.CODEX_DEFAULT;
        public String codexSessionId = "";
        public String createdAt = WorkspaceData.now();
        public List<ChatMessage> messages = new ArrayList<>();
        public Set<String> unseenCompletionIds = new HashSet<>();

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (name == null || name.isBlank()) name = "Nova conversa";
            if (privateAgentId == null) privateAgentId = "";
            if (codexModel == null) codexModel = "";
            if (codexSpeed == null) codexSpeed = CodexSpeed.CODEX_DEFAULT;
            if (codexSessionId == null) codexSessionId = "";
            if (createdAt == null) createdAt = WorkspaceData.now();
            if (messages == null) messages = new ArrayList<>();
            if (unseenCompletionIds == null) unseenCompletionIds = new HashSet<>();
        }

        public boolean isPrivate() {
            return privateAgentId != null && !privateAgentId.isBlank();
        }

        public boolean isCodex() { return codexChat; }
    }

    /** A message waiting for a local time or a Codex rate-limit window to renew. */
    public static final class ScheduledMessage {
        public String id = WorkspaceData.id();
        public String chatId = "";
        public String agentId = "";
        public String text = "";
        public String replyToMessageId = "";
        public String replyText = "";
        public int replySelectionStart = -1;
        public int replySelectionEnd = -1;
        public List<String> attachments = new ArrayList<>();
        public String kind = "time";
        public long dueAt;
        public long createdAt = System.currentTimeMillis();
        public long lastAttemptAt;
        public String lastError = "";

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (chatId == null) chatId = "";
            if (agentId == null) agentId = "";
            if (text == null) text = "";
            if (replyToMessageId == null) replyToMessageId = "";
            if (replyText == null) replyText = "";
            if (attachments == null) attachments = new ArrayList<>();
            if (kind == null) kind = "time";
            if (lastError == null) lastError = "";
        }
    }

    public static final class Agent {
        public static final List<String> VISUAL_IDS = List.of("orbe", "gota", "cubo", "astro", "nuvem",
                "prisma", "pingo", "folha", "faísca", "hexa");
        public String id = WorkspaceData.id();
        public String name = "";
        public String role = "";
        public String instructions = "";
        public String color = "#6c9ed6";
        public String eyeColor = "#14171b";
        public String visualId = "";
        public AgentAnimations animations = new AgentAnimations();
        public String model = "Padrão do Codex";
        public String reasoningEffort = "Padrão";
        public CodexSpeed codexSpeed = CodexSpeed.CODEX_DEFAULT;
        public String sessionId = "";
        public Map<String, String> chatSessions = new HashMap<>();
        public boolean canEditFiles = false;
        public boolean canUseKnowledge = true;
        public String status = "disponível";

        public static Agent template(String name, String role, String instructions, String color, boolean canEditFiles) {
            Agent a = new Agent();
            a.name = name;
            a.role = role;
            a.instructions = instructions;
            a.color = color;
            a.canEditFiles = canEditFiles;
            return a;
        }
    }

    public static final class ChatAnnotation {
        public String messageId = "";
        public String sender = "";
        public String quote = "";
        public String comment = "";
        public int start = -1;
        public int end = -1;

        public ChatAnnotation copy() {
            ChatAnnotation result = new ChatAnnotation();
            result.messageId = messageId;
            result.sender = sender;
            result.quote = quote;
            result.comment = comment;
            result.start = start;
            result.end = end;
            return result;
        }
    }

    public static final class ChatMessage {
        public String id = WorkspaceData.id();
        public String agentId = "";
        public String sender = "";
        public String text = "";
        public String time = WorkspaceData.now();
        public String kind = "system";
        public String taskId = "";
        public String progressType = "";
        public String replyToMessageId = "";
        public String replySender = "";
        public String replyText = "";
        public int replySelectionStart = -1;
        public int replySelectionEnd = -1;
        public List<ChatAnnotation> annotations = new ArrayList<>();
        public List<String> attachments = new ArrayList<>();

        public static ChatMessage of(String kind, String agentId, String sender, String text) {
            ChatMessage m = new ChatMessage();
            m.kind = kind;
            m.agentId = agentId;
            m.sender = sender;
            m.text = text;
            return m;
        }
    }

    public static final class Task {
        public String id = WorkspaceData.id();
        public String chatId = "";
        public String title = "";
        public String agentId = "";
        public String prompt = "";
        // Null for older tasks. An empty string records the Codex default at send time.
        public String codexModel;
        // Individual chats record this at send time. Agent tasks record it on their first run.
        public CodexSpeed codexSpeed;
        public String delegatedFromMessageId = "";
        public int delegationDepth = 0;
        public List<String> followupAgentIds = new ArrayList<>();
        public String handoffPlan = "";
        public boolean resumeAfterQuota;
        public String quotaSessionId = "";
        public List<String> attachments = new ArrayList<>();
        public String status = "Na fila";
        public int progress = 0;
        public String createdAt = WorkspaceData.now();
        public String updatedAt = WorkspaceData.now();
    }

    public static final class Approval {
        public String id = WorkspaceData.id();
        public String taskId = "";
        public String agentId = "";
        public String kind = "permission";
        public String title = "";
        public String detail = "";
        public String actionPreview = "";
        public String risk = "Médio";
        public String status = "Pendente";
        public String createdAt = WorkspaceData.now();
        public List<QuestionChoice> choices = new ArrayList<>();
        public int recommendedChoice = 0;
        public int selectedChoice = 0;
        public String responseDraft = "";
        public String response = "";

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (kind == null || kind.isBlank()) kind = "permission";
            if (title == null) title = "";
            if (detail == null) detail = "";
            if (actionPreview == null) actionPreview = "";
            if (risk == null) risk = "Médio";
            if (status == null) status = "Pendente";
            if (choices == null) choices = new ArrayList<>();
            if (responseDraft == null) responseDraft = "";
            if (response == null) response = "";
        }
    }

    public static final class QuestionChoice {
        public String title = "";
        public String description = "";

        public QuestionChoice() { }

        public QuestionChoice(String title, String description) {
            this.title = title;
            this.description = description;
        }
    }

    public static final class KnowledgeFile {
        public String id = WorkspaceData.id();
        public String name = "";
        public String storedPath = "";
        public String addedAt = WorkspaceData.now();
        public long size = 0;
        public String indexedPath = "";
        public String status = "Indexado";
        public String error = "";
        public int chunkCount = 0;

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (name == null) name = "";
            if (storedPath == null) storedPath = "";
            if (indexedPath == null) indexedPath = "";
            if (status == null) status = "Indexado";
            if (error == null) error = "";
        }
    }

    public static final class McpServer {
        public String id = WorkspaceData.id();
        public String name = "";
        public String command = "";
        public String arguments = "";
        public String url = "";
        public boolean enabled = true;

        public void normalize() {
            if (id == null || id.isBlank()) id = WorkspaceData.id();
            if (name == null) name = "";
            if (command == null) command = "";
            if (arguments == null) arguments = "";
            if (url == null) url = "";
        }
    }
}
