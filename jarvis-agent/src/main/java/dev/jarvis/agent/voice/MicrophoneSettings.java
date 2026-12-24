package dev.jarvis.agent.voice;

import java.awt.Frame;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.BooleanSupplier;
import javax.swing.*;

/** Local settings only. Opening this window never opens a microphone or starts a voice request. */
final class MicrophoneSettings {
    private MicrophoneSettings() {}

    static JDialog create(BooleanSupplier canChange) {
        var dialog = new JDialog((Frame) null, "NEXA · Micro cho phiên này");
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var panel = new JPanel(new GridLayout(0, 1, 0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(14, 18, 14, 18));
        var inputs = new JComboBox<String>();
        inputs.addItem("Mặc định Windows");
        AudioInput.inputs().forEach(inputs::addItem);
        if (!AudioInput.selected().isBlank()) {
            inputs.getModel().setSelectedItem(AudioInput.selected());
        }
        var hint = new JLabel();
        var meter = new JProgressBar(-80, 0);
        meter.setStringPainted(true);
        panel.add(new JLabel("Đầu vào cho từ khóa và câu lệnh · Chỉ áp dụng đến khi thoát Agent"));
        panel.add(inputs);
        panel.add(hint);
        panel.add(meter);
        panel.add(new JLabel("Mức âm tại máy khi nghe từ khóa hoặc thu lệnh."));
        inputs.addActionListener(e -> {
            if (canChange.getAsBoolean()) {
                AudioInput.select(inputs.getSelectedIndex() == 0 ? "" : (String) inputs.getSelectedItem());
            } else {
                inputs.getModel().setSelectedItem(AudioInput.selected().isBlank() ? inputs.getItemAt(0) : AudioInput.selected());
            }
        });
        var timer = new Timer(125, e -> {
            boolean allowed = canChange.getAsBoolean();
            inputs.setEnabled(allowed);
            hint.setText(allowed ? "Chọn đúng micro, sau đó dùng nút nói trong NEXA."
                    : "Tắt nghe từ khóa và chờ hết lượt nói để đổi micro.");
            int db = AudioInput.level();
            meter.setValue(db);
            meter.setString(db < -80 ? "Chưa nhận tín hiệu" : db + " dBFS");
        });
        timer.setInitialDelay(0);
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowOpened(WindowEvent e) { timer.start(); }
            @Override public void windowClosed(WindowEvent e) { timer.stop(); }
        });
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(null);
        return dialog;
    }
}
