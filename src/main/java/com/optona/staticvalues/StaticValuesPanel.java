package com.optona.staticvalues;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.DoubleClickListener;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Font;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The tool window content: pick a running application, search its static strings, change them. */
final class StaticValuesPanel extends JPanel implements Disposable {
    private static final String[] SCOPE_LABELS = {"Project classes", "Project and libraries", "Everything (with JDK)"};
    private static final String[] SCOPE_IDS = {"project", "app", "all"};
    private static final String[] WHERE_LABELS = {"Key or value", "Key", "Value"};
    private static final String[] WHERE_IDS = {"both", "key", "value"};
    private static final int VALUE_PREVIEW = 400;

    private final Project project;
    private final SessionRegistry registry;
    private final Runnable registryListener = () -> ApplicationManager.getApplication().invokeLater(this::reloadSessions);

    private final ComboBox<AgentSession> apps = new ComboBox<>();
    private final SearchTextField search = new SearchTextField(false);
    private final ComboBox<String> scope = new ComboBox<>(SCOPE_LABELS);
    private final ComboBox<String> where = new ComboBox<>(WHERE_LABELS);
    private final JBCheckBox matchCase = new JBCheckBox("Match case");
    private final JBCheckBox maps = new JBCheckBox("Map entries", true);
    private final EntryModel model = new EntryModel();
    private final JBTable table = new JBTable(model);
    private final JBLabel status = new JBLabel(" ");
    private final JButton attach = new JButton("Attach...");
    private final JButton detach = new JButton("Detach");
    private final Timer debounce = new Timer(350, e -> rescan());
    private long scanSeq;
    private boolean reloading;

    StaticValuesPanel(Project project) {
        super(new BorderLayout());
        this.project = project;
        this.registry = SessionRegistry.getInstance(project);
        debounce.setRepeats(false);

        apps.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                String text = value instanceof AgentSession s ? s.title() : "No running application";
                return super.getListCellRendererComponent(list, text, index, selected, focus);
            }
        });
        apps.addActionListener(e -> {
            if (!reloading) rescan();
        });
        search.getTextEditor().getEmptyText().setText("Search class, field, map key or value");
        search.addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                debounce.restart();
            }
        });
        scope.addActionListener(e -> rescan());
        where.addActionListener(e -> rescan());
        matchCase.addActionListener(e -> rescan());
        maps.addActionListener(e -> rescan());
        maps.setToolTipText("Also list String entries of static maps and Properties");
        JButton refresh = new JButton(AllIcons.Actions.Refresh);
        refresh.setToolTipText("Read the values again from the application");
        refresh.addActionListener(e -> rescan());

        attach.setToolTipText("Attach to a Java application that is already running, without restarting it");
        attach.addActionListener(e -> chooseJvm());
        detach.setToolTipText("Disconnect from the selected application. It keeps running and can be attached again.");
        detach.addActionListener(e -> {
            AgentSession session = session();
            if (session != null) session.disconnect();
        });

        JPanel bar = new JPanel();
        bar.setLayout(new BoxLayout(bar, BoxLayout.X_AXIS));
        bar.setBorder(JBUI.Borders.empty(4, 6));
        for (Component c : new Component[]{apps, attach, detach, search, where, scope, matchCase, maps, refresh}) {
            bar.add(c);
            bar.add(Box.createHorizontalStrut(JBUI.scale(6)));
        }
        add(bar, BorderLayout.NORTH);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setShowGrid(false);
        table.getEmptyText().setText("Start your application with Run or Debug");
        table.getEmptyText().appendLine("Attach to a running application...", SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES,
                e -> chooseJvm());
        table.getColumnModel().getColumn(0).setPreferredWidth(JBUI.scale(420));
        table.getColumnModel().getColumn(1).setPreferredWidth(JBUI.scale(520));
        table.getColumnModel().getColumn(2).setPreferredWidth(JBUI.scale(110));
        table.getColumnModel().getColumn(3).setPreferredWidth(JBUI.scale(80));
        table.setDefaultRenderer(Object.class, new EntryRenderer());
        new DoubleClickListener() {
            @Override
            protected boolean onDoubleClick(@NotNull MouseEvent e) {
                edit();
                return true;
            }
        }.installOn(table);
        table.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "staticvalues.edit");
        table.getActionMap().put("staticvalues.edit", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                edit();
            }
        });
        installPopup();
        add(new JBScrollPane(table), BorderLayout.CENTER);

        status.setBorder(JBUI.Borders.empty(3, 8));
        add(status, BorderLayout.SOUTH);

        registry.addListener(registryListener);
        reloadSessions();
        if (session() == null) rescan();
    }

    private void installPopup() {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem change = new JMenuItem("Change Value...");
        change.addActionListener(e -> edit());
        JMenuItem revert = new JMenuItem("Revert to Original");
        revert.addActionListener(e -> revert());
        JMenuItem copyKey = new JMenuItem("Copy Key");
        copyKey.addActionListener(e -> copy(true));
        JMenuItem copyValue = new JMenuItem("Copy Value");
        copyValue.addActionListener(e -> copy(false));
        menu.add(change);
        menu.add(revert);
        menu.addSeparator();
        menu.add(copyKey);
        menu.add(copyValue);
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                show(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                show(e);
            }

            private void show(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int row = table.rowAtPoint(e.getPoint());
                if (row < 0) return;
                table.setRowSelectionInterval(row, row);
                StaticEntry entry = selected();
                AgentSession session = session();
                revert.setEnabled(entry != null && session != null && session.changes().containsKey(entry.id()));
                menu.show(table, e.getX(), e.getY());
            }
        });
    }

    private AgentSession session() {
        return (AgentSession) apps.getSelectedItem();
    }

    private StaticEntry selected() {
        int row = table.getSelectedRow();
        return row < 0 ? null : model.rows.get(table.convertRowIndexToModel(row));
    }

    /** Keeps the selected application when it is still running, otherwise selects the newest one. */
    private void reloadSessions() {
        if (project.isDisposed()) return;
        AgentSession previous = session();
        List<AgentSession> sessions = registry.sessions();
        reloading = true;
        try {
            apps.setModel(new DefaultComboBoxModel<>(sessions.toArray(new AgentSession[0])));
            if (previous != null && sessions.contains(previous)) {
                apps.setSelectedItem(previous);
            } else if (!sessions.isEmpty()) {
                apps.setSelectedItem(sessions.get(sessions.size() - 1));
            }
        } finally {
            reloading = false;
        }
        if (session() != previous) rescan();
    }

    private void rescan() {
        debounce.stop();
        long seq = ++scanSeq;
        AgentSession session = session();
        detach.setEnabled(session != null);
        if (session == null) {
            model.set(List.of(), null);
            status.setText("No application attached. Start one with Run or Debug, or use Attach for one that is already running.");
            return;
        }
        status.setText("Searching...");
        long started = System.nanoTime();
        session.scan(SCOPE_IDS[scope.getSelectedIndex()], search.getText().trim(), WHERE_IDS[where.getSelectedIndex()],
                        matchCase.isSelected(), StaticValuesSettings.settings().maxRows, maps.isSelected())
                .whenComplete((result, error) -> ApplicationManager.getApplication().invokeLater(() -> {
                    if (seq != scanSeq || project.isDisposed()) return;
                    if (error != null) {
                        model.set(List.of(), session);
                        status.setText("Search failed: " + message(error));
                        return;
                    }
                    StaticEntry keep = selected();
                    model.set(result.rows(), session);
                    reselect(keep);
                    long ms = (System.nanoTime() - started) / 1_000_000;
                    status.setText(result.rows().size() + (result.truncated() ? "+ strings (first " + result.rows().size()
                            + " shown, narrow the search)" : result.rows().size() == 1 ? " string" : " strings")
                            + " in " + result.classes() + (result.classes() == 1 ? " class, " : " classes, ") + ms
                            + " ms. Double-click a row to change its value.");
                }));
    }

    /** Lists the running Java processes and loads the agent into the chosen one. */
    private void chooseJvm() {
        Set<String> attached = new HashSet<>();
        for (AgentSession s : registry.sessions()) attached.add(s.pid());
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            List<JvmAttacher.Jvm> jvms;
            try {
                jvms = JvmAttacher.list(attached);
            } catch (Throwable t) {
                ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project,
                        "Could not list the running Java applications:\n" + message(t), "Static Values"));
                return;
            }
            ApplicationManager.getApplication().invokeLater(() -> {
                if (project.isDisposed()) return;
                if (jvms.isEmpty()) {
                    Messages.showInfoMessage(project, "No other running Java application was found.", "Static Values");
                    return;
                }
                JBPopupFactory.getInstance().createPopupChooserBuilder(jvms)
                        .setTitle("Attach to Running Application")
                        .setRenderer(new DefaultListCellRenderer() {
                            @Override
                            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                                String text = value instanceof JvmAttacher.Jvm jvm ? jvm.title() : String.valueOf(value);
                                return super.getListCellRendererComponent(list, text, index, selected, focus);
                            }
                        })
                        .setNamerForFiltering(JvmAttacher.Jvm::title)
                        .setItemChosenCallback(this::attachTo)
                        .createPopup()
                        .showUnderneathOf(attach);
            });
        });
    }

    private void attachTo(JvmAttacher.Jvm jvm) {
        status.setText("Attaching to pid " + jvm.pid() + "...");
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                JvmAttacher.attach(project, jvm);
                // The agent connects on its own thread; the application appears in the list when it has.
            } catch (Throwable t) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (project.isDisposed()) return;
                    if (session() == null) status.setText("Could not attach to pid " + jvm.pid() + ".");
                    Messages.showErrorDialog(project, "Could not attach to " + jvm.title() + ":\n" + message(t)
                            + "\n\nThe application must run as the same user on a HotSpot JVM that allows attaching "
                            + "(not started with -XX:+DisableAttachMechanism).", "Static Values");
                });
            }
        });
    }

    private void reselect(StaticEntry keep) {
        if (keep == null) return;
        for (int i = 0; i < model.rows.size(); i++) {
            if (model.rows.get(i).id().equals(keep.id())) {
                int view = table.convertRowIndexToView(i);
                table.setRowSelectionInterval(view, view);
                return;
            }
        }
    }

    private void edit() {
        StaticEntry entry = selected();
        AgentSession session = session();
        if (entry == null || session == null) return;
        if (entry.truncated()) {
            Messages.showInfoMessage(project, "This value is too long to edit here.", "Static Values");
            return;
        }
        EditValueDialog dialog = new EditValueDialog(project, entry);
        if (!dialog.showAndGet()) return;
        apply(session, entry, dialog.value(), dialog.inPlace());
    }

    private void revert() {
        StaticEntry entry = selected();
        AgentSession session = session();
        if (entry == null || session == null) return;
        AgentSession.Change change = session.changes().get(entry.id());
        if (change != null) apply(session, entry, change.original(), change.inPlace());
    }

    private void apply(AgentSession session, StaticEntry entry, String value, boolean inPlace) {
        session.set(entry, value, inPlace).whenComplete((message, error) -> ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) return;
            if (error != null) {
                Messages.showErrorDialog(project, "Could not change " + entry.key() + ":\n" + message(error), "Static Values");
            }
            // Read the values back from the application instead of trusting what we sent.
            rescan();
        }));
    }

    private void copy(boolean key) {
        StaticEntry entry = selected();
        if (entry == null) return;
        String text = key ? entry.key() : entry.value();
        if (text != null) CopyPasteManager.getInstance().setContents(new StringSelection(text));
    }

    private static String message(Throwable error) {
        Throwable t = error;
        while (t.getCause() != null && t instanceof java.util.concurrent.CompletionException) t = t.getCause();
        return t.getMessage() == null ? t.toString() : t.getMessage();
    }

    @Override
    public void dispose() {
        debounce.stop();
        registry.removeListener(registryListener);
    }

    private static final class EntryModel extends AbstractTableModel {
        private static final String[] COLUMNS = {"Key", "Value", "Kind", "From"};
        private List<StaticEntry> rows = new ArrayList<>();
        private AgentSession session;

        void set(List<StaticEntry> rows, AgentSession session) {
            this.rows = new ArrayList<>(rows);
            this.session = session;
            fireTableDataChanged();
        }

        boolean changed(int row) {
            return session != null && session.changes().containsKey(rows.get(row).id());
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            StaticEntry e = rows.get(row);
            return switch (column) {
                case 0 -> e.key();
                case 1 -> preview(e.value());
                case 2 -> changed(row) ? e.kind() + ", changed" : e.kind();
                default -> e.originText();
            };
        }

        private static String preview(String value) {
            if (value == null) return "null";
            String cut = value.length() > VALUE_PREVIEW ? value.substring(0, VALUE_PREVIEW) + "..." : value;
            return cut.replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t");
        }
    }

    /** Changed rows are bold. */
    private final class EntryRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
            Component c = super.getTableCellRendererComponent(t, value, selected, false, row, column);
            boolean changed = model.changed(t.convertRowIndexToModel(row));
            c.setFont(t.getFont().deriveFont(changed ? Font.BOLD : Font.PLAIN));
            setBorder(JBUI.Borders.empty(0, 8));
            return c;
        }
    }
}
