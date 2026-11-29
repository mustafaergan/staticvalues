package com.optona.staticvalues;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;

/** The "Static Values" tool window. */
public final class StaticValuesToolWindowFactory implements ToolWindowFactory, DumbAware {
    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        StaticValuesPanel panel = new StaticValuesPanel(project);
        Content content = ContentFactory.getInstance().createContent(panel, "", false);
        content.setCloseable(false);
        Disposer.register(content, panel);
        toolWindow.getContentManager().addContent(content);
        toolWindow.setAdditionalGearActions(new DefaultActionGroup(new AttachToggle()));
    }

    /** Gear menu: whether applications started from now on get the agent. */
    private static final class AttachToggle extends ToggleAction implements DumbAware {
        AttachToggle() {
            super("Attach to Applications Started with Run or Debug");
        }

        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public boolean isSelected(@NotNull AnActionEvent e) {
            return StaticValuesSettings.settings().attach;
        }

        @Override
        public void setSelected(@NotNull AnActionEvent e, boolean state) {
            StaticValuesSettings.settings().attach = state;
        }
    }
}
