package application.module.node.gui.wizard;

import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Window;
import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs a blocking task (server start, SQL provisioning) off the EDT while a
 * small modal "please wait" dialog keeps the wizard repainting and blocks
 * further input. Without a parent window (headless unit tests) or off the EDT
 * the task simply runs inline.
 * <p>
 * The task may touch Swing only through {@link #edt(Runnable)}.
 * </p>
 */
public final class WizardBusy {

    private WizardBusy() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * @param parent the owner window (null: run inline)
     * @param title  the dialog text
     * @param task   the blocking work
     * @return the task result
     * @throws Exception the task's own exception
     */
    public static <T> T call(Window parent, String title, Callable<T> task) throws Exception {
        if (parent == null || !SwingUtilities.isEventDispatchThread()) {
            return task.call();
        }
        JDialog dialog = new JDialog(parent, title, java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        JProgressBar bar = new JProgressBar();
        bar.setIndeterminate(true);
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(javax.swing.BorderFactory.createEmptyBorder(12, 16, 12, 16));
        content.add(new JLabel(title), BorderLayout.NORTH);
        content.add(bar, BorderLayout.CENTER);
        dialog.setContentPane(content);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);

        AtomicBoolean finished = new AtomicBoolean();
        SwingWorker<T, Void> worker = new SwingWorker<>() {
            @Override
            protected T doInBackground() throws Exception {
                return task.call();
            }

            @Override
            protected void done() {
                finished.set(true);
                dialog.dispose();
            }
        };
        worker.execute();
        // done() is queued on the EDT, so it cannot run before this check.
        if (!finished.get()) {
            dialog.setVisible(true);
        }
        try {
            return worker.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            throw e;
        }
    }

    /** Runs a Swing update on the EDT (inline when already there), waiting for it. */
    public static void edt(Runnable update) {
        if (SwingUtilities.isEventDispatchThread()) {
            update.run();
            return;
        }
        try {
            SwingUtilities.invokeAndWait(update);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        }
    }
}
