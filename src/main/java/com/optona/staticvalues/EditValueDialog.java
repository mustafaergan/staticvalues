package com.optona.staticvalues;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;

/** Edits one value and chooses how it is applied in the running application. */
final class EditValueDialog extends DialogWrapper {
    private static final String ASSIGN_FIELD = "Assign a new string to the field";
    private static final String ASSIGN_MAP = "Put a new string into the map";
    private static final String IN_PLACE = "Rewrite the existing string in place";

    private final StaticEntry entry;
    private final JBTextArea text = new JBTextArea();
    private final ComboBox<String> mode = new ComboBox<>();
    private final JBLabel hint = new JBLabel();

    EditValueDialog(Project project, StaticEntry entry) {
        super(project);
        this.entry = entry;
        setTitle("Change Static Value");
        setOKButtonText("Apply");
        text.setText(entry.value() == null ? "" : entry.value());
        text.setRows(6);
        text.setColumns(60);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        mode.addItem(entry.mapEntry() ? ASSIGN_MAP : ASSIGN_FIELD);
        if (entry.value() != null) mode.addItem(IN_PLACE);
        // A final String is usually a compile-time constant: its users hold the literal, not the field.
        if (entry.isFinal() && !entry.mapEntry() && entry.value() != null) mode.setSelectedItem(IN_PLACE);
        mode.addActionListener(e -> updateHint());
        hint.setForeground(UIUtil.getContextHelpForeground());
        updateHint();
        init();
    }

    private void updateHint() {
        String html;
        if (inPlace()) {
            html = "The string object itself is changed, so code that uses it as an inlined constant sees the new text too. "
                    + "Every other use of the same literal in the application changes as well. Text that the compiler "
                    + "merged into a longer constant (\"prefix\" + CONSTANT) cannot be changed.";
        } else if (entry.mapEntry()) {
            html = "Calls <code>put</code> on the map. Fails if the map is unmodifiable.";
        } else if (entry.isFinal()) {
            html = "Code that reads the field at run time sees the new value. Compile-time constants are inlined where "
                    + "they are used, so for those choose \"" + IN_PLACE + "\".";
        } else {
            html = "The field points to a new string; the next read of the field sees it.";
        }
        hint.setText("<html><div style='width:420px'>" + html + "</div></html>");
    }

    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        JBLabel key = new JBLabel(entry.key() + "   (" + entry.kind() + ")");
        key.setCopyable(true);
        panel.add(key, BorderLayout.NORTH);
        panel.add(new JBScrollPane(text), BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        south.add(mode, BorderLayout.NORTH);
        south.add(hint, BorderLayout.CENTER);
        panel.add(south, BorderLayout.SOUTH);
        return panel;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return text;
    }

    String value() {
        return text.getText();
    }

    boolean inPlace() {
        return IN_PLACE.equals(mode.getSelectedItem());
    }
}
