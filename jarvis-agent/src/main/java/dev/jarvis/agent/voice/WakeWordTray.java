package dev.jarvis.agent.voice;

import java.awt.AWTException;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CheckboxMenuItem;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.Toolkit;
import java.awt.TrayIcon;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.WindowConstants;

public final class WakeWordTray implements AutoCloseable {
    private static final URI DASHBOARD = URI.create("http://127.0.0.1:4200");
    private final AtomicBoolean enabled = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("jarvis-wake-word").daemon().factory());
    private final WakeWordController controller;
    private final boolean configured;
    private ScheduledFuture<?> polling;
    private TrayIcon icon;
    private MenuItem status;
    private CheckboxMenuItem toggle;
    private JDialog popup;
    private JDialog microphone;
    private BooleanSupplier busy = () -> false;
    private java.util.function.Consumer<java.util.UUID> activation;

    private WakeWordTray(boolean configured, BooleanSupplier desktop, WakeWordController.OpenCapture capture) {
        this.configured = configured;
        controller = new WakeWordController(() -> enabled.get() && !closed.get(), desktop, capture,
                state -> EventQueue.invokeLater(() -> render(state)));
    }

    public static WakeWordTray start(Runnable exit) { return start(exit,null,()->false); }

    public static WakeWordTray start(Runnable exit,java.util.function.Consumer<java.util.UUID> activation,BooleanSupplier busy) {
        try { VoiceCapture.logModels(); } catch (RuntimeException | LinkageError diagnosticsOnly) { }
        Path model = Path.of(System.getProperty("jarvis.wake.model",
                Path.of(".local", "wake-models", SherpaWakeWordDetector.MODEL).toString()));
        var tray=start(SherpaWakeWordDetector.available(model), ()->WindowsDesktop.unlocked()&&!busy.getAsBoolean(),
                MicrophoneCapture.using(() -> new SherpaWakeWordDetector(model)), exit);
        tray.activation=activation; tray.busy=busy; return tray;
    }

    static WakeWordTray start(boolean configured, BooleanSupplier desktop, WakeWordController.OpenCapture capture,
                              Runnable exit) {
        var tray = new WakeWordTray(configured, desktop, capture);
        EventQueue.invokeLater(() -> tray.install(exit));
        return tray;
    }

    private void install(Runnable exit) {
        if (closed.get() || GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) {
            return;
        }
        var menu = new PopupMenu();
        status = new MenuItem("Microphone off");
        status.setEnabled(false);
        menu.add(status);

        toggle = new CheckboxMenuItem("Always Listening");
        toggle.addItemListener(event -> {if(activation==null)setEnabled(toggle.getState());else {toggle.setState(enabled.get());icon.displayMessage("NEXA","Configure Always Listening in NEXA Settings.",TrayIcon.MessageType.INFO);}});
        menu.add(toggle);
        var input = new MenuItem("Thiết lập micro…");
        input.addActionListener(e -> {
            if (closed.get()) return;
            if (microphone == null || !microphone.isDisplayable()) {
                microphone = MicrophoneSettings.create(() ->
                        !closed.get() && !enabled.get() && !busy.getAsBoolean() && WindowsDesktop.unlocked());
            }
            microphone.setVisible(true);
        });
        menu.add(input);
        var dashboard = new MenuItem("Open Angular Dashboard");
        dashboard.addActionListener(event -> openDashboard());
        menu.add(dashboard);
        menu.addSeparator();
        var quit = new MenuItem("Exit");
        quit.addActionListener(event -> {
            setEnabled(false);
            exit.run();
        });
        menu.add(quit);

        icon = new TrayIcon(micImage(Color.GRAY), "NEXA · Microphone off", menu);
        icon.setImageAutoSize(true);
        try {
            SystemTray.getSystemTray().add(icon);
        } catch (AWTException unavailable) {
            icon = null;
            System.out.println("NEXA Wake Word tray is unavailable.");
        }
    }

    public void configure(boolean listen) { EventQueue.invokeLater(()->setEnabled(listen)); }
    public void relinquish() { try {worker.submit(controller::stop).get(2,TimeUnit.SECONDS);} catch(Exception unavailable){throw new IllegalStateException("Wake microphone could not release",unavailable);} }

    synchronized void setEnabled(boolean listen) {
        if (closed.get() || icon == null) {
            return;
        }
        if (listen && !configured) {
            toggle.setState(false);
            status.setLabel("Wake model missing · Run setup-wake-word.ps1");
            icon.displayMessage("NEXA", "Run scripts/setup-wake-word.ps1 to install the wake model, then restart Agent.",
                    TrayIcon.MessageType.INFO);
            return;
        }
        if (enabled.getAndSet(listen) == listen) {
            return;
        }
        toggle.setState(listen);
        if (listen) {
            polling = worker.scheduleWithFixedDelay(() -> controller.poll(System.nanoTime()), 0, 15,
                    TimeUnit.MILLISECONDS);
        } else {
            polling.cancel(false);
            polling = null;
            if (popup != null) {
                popup.setVisible(false);
            }
            worker.execute(controller::stop);
        }
    }

    private void render(WakeWordController.State state) {
        if (closed.get() || icon == null || (!enabled.get() && state != WakeWordController.State.OFF)) {
            return;
        }
        String label = switch (state) {
            case OFF -> "Microphone off";
            case PAUSED -> "Microphone paused · Windows desktop unavailable";
            case STARTING -> "Starting wake word detector";
            case LISTENING -> "Microphone active · Listening for Nexa";
            case ACTIVATED -> "Activated · Microphone off";
            case COOLDOWN -> "Microphone paused · Cooldown";
            case ERROR -> "Wake word unavailable · Check wake model and microphone";
        };
        Color color = switch (state) {
            case LISTENING -> new Color(23, 159, 86);
            case ACTIVATED -> new Color(25, 145, 180);
            case ERROR -> new Color(196, 105, 17);
            default -> Color.GRAY;
        };
        status.setLabel(label);
        icon.setToolTip("NEXA · " + label);
        icon.setImage(micImage(color));
        if (state == WakeWordController.State.ACTIVATED) {
            if (activation == null) showPopup();
            else if (!worker.isShutdown()) worker.execute(() -> {
                if (!canGreet()) return;
                WakeGreeting.play(this::canGreet);
                if (canGreet()) activation.accept(java.util.UUID.randomUUID());
                controller.dismiss(System.nanoTime());
            });
        } else if (popup != null) {
            popup.setVisible(false);
        }
    }

    private boolean canGreet() {
        return enabled.get() && !closed.get() && !busy.getAsBoolean() && WindowsDesktop.unlocked();
    }

    private void showPopup() {
        if (popup == null) {
            popup = new JDialog((Frame) null, "NEXA");
            popup.setType(java.awt.Window.Type.UTILITY);
            popup.setAlwaysOnTop(true);
            popup.setAutoRequestFocus(false);
            popup.setResizable(false);
            popup.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            popup.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent event) {
                    cancelPopup();
                }
            });
            var body = new JPanel(new BorderLayout(0, 10));
            body.setBorder(BorderFactory.createEmptyBorder(14, 14, 12, 14));
            body.add(new JLabel("NEXA · Activated"), BorderLayout.NORTH);
            body.add(new JLabel("Transcript unavailable until Cloud Voice is configured."), BorderLayout.CENTER);
            var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            var cancel = new JButton("Cancel");
            cancel.addActionListener(event -> cancelPopup());
            actions.add(cancel);
            var mute = new JButton("Mute Microphone");
            mute.addActionListener(event -> setEnabled(false));
            actions.add(mute);
            var dashboard = new JButton("Open Angular Dashboard");
            dashboard.addActionListener(event -> openDashboard());
            actions.add(dashboard);
            body.add(actions, BorderLayout.SOUTH);
            popup.setContentPane(body);
            popup.pack();
            var bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            popup.setLocation(bounds.x + Math.max(0, bounds.width - popup.getWidth() - 20),
                    bounds.y + Math.max(0, bounds.height - popup.getHeight() - 20));
        }
        popup.setVisible(true);
    }

    private void cancelPopup() {
        popup.setVisible(false);
        synchronized (this) {
            if (!closed.get()) {
                worker.execute(() -> controller.dismiss(System.nanoTime()));
            }
        }
    }

    private void openDashboard() {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            try {
                Desktop.getDesktop().browse(DASHBOARD);
                return;
            } catch (IOException unavailable) {
                // Show the address if Windows cannot open the default browser.
            }
        }
        icon.displayMessage("NEXA Dashboard", DASHBOARD.toString(), TrayIcon.MessageType.INFO);
    }

    private static BufferedImage micImage(Color color) {
        var image = new BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setColor(color);
        graphics.fillOval(0, 0, 24, 24);
        graphics.setColor(Color.WHITE);
        graphics.fillRoundRect(10, 4, 4, 10, 4, 4);
        graphics.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        graphics.drawArc(7, 7, 10, 10, 180, 180);
        graphics.drawLine(12, 17, 12, 20);
        graphics.drawLine(9, 20, 15, 20);
        graphics.dispose();
        return image;
    }

    @Override
    public void close() {
        synchronized (this) {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            enabled.set(false);
            if (polling != null) {
                polling.cancel(false);
            }
            worker.execute(controller::stop);
            worker.shutdown();
        }
        EventQueue.invokeLater(() -> {
            if (popup != null) {
                popup.dispose();
            }
            if (microphone != null) microphone.dispose();
            if (icon != null) {
                SystemTray.getSystemTray().remove(icon);
            }
        });
        try {
            worker.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
