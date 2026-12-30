package vn.hutech.nhom07.bt03;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.TitledBorder;
import java.awt.*;
import java.io.File;
import java.net.NetworkInterface;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;

/**
 * Ứng dụng chính Bài 08 - BT03 (Phân phối tệp đồng thời qua UDP Multicast) - Nhóm 07.
 * Hỗ trợ:
 * - Chế độ giao diện đồ họa Java Swing (mặc định khi chạy không tham số).
 * - Chế độ dòng lệnh CLI (truyền --cli ...) để kiểm thử nhanh hoặc tự động hóa đo đạc.
 */
public class MainApp extends JFrame {

    private final JLabel clockLabel = new JLabel();
    private MulticastFileSender activeSender;
    private MulticastFileReceiver activeReceiver;
    private TcpBenchmark.TcpReceiver activeTcpReceiver;

    public MainApp() {
        super("BAI 08 - BT03: Phan phoi tep UDP Multicast | Nhom 07 (239.255.7.1:5070 | M071)");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(980, 720);
        setMinimumSize(new Dimension(880, 640));
        setLocationRelativeTo(null);

        // Thanh trạng thái trên cùng hiển thị Hostname/IP và đồng hồ hệ thống phục vụ chụp minh chứng
        JPanel topBar = new JPanel(new BorderLayout());
        topBar.setBackground(new Color(24, 58, 109));
        topBar.setBorder(new EmptyBorder(8, 12, 8, 12));

        JLabel titleLbl = new JLabel("NHÓM 07 – BT03 PHÂN PHỐI TỆP MULTICAST | Nhóm: 239.255.7.1:5070 | Unicast: 5071 | Magic: M071");
        titleLbl.setForeground(Color.WHITE);
        titleLbl.setFont(new Font("Segoe UI", Font.BOLD, 13));

        clockLabel.setForeground(new Color(255, 230, 128));
        clockLabel.setFont(new Font("Consolas", Font.BOLD, 12));
        updateClock();
        new Timer(1000, e -> updateClock()).start();

        topBar.add(titleLbl, BorderLayout.WEST);
        topBar.add(clockLabel, BorderLayout.EAST);

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(new Font("Segoe UI", Font.BOLD, 13));
        tabs.addTab("1. Multicast Sender", createSenderTab());
        tabs.addTab("2. Multicast Receiver", createReceiverTab());
        tabs.addTab("3. So sánh TCP (1-3 máy)", createTcpTab());
        tabs.addTab("4. Công cụ kiểm thử & Lệnh", createToolsTab());

        setLayout(new BorderLayout());
        add(topBar, BorderLayout.NORTH);
        add(tabs, BorderLayout.CENTER);
    }

    private void stylePrimaryButton(JButton btn, Color bgColor) {
        btn.setUI(new javax.swing.plaf.basic.BasicButtonUI());
        btn.setBackground(bgColor);
        btn.setForeground(Color.WHITE);
        btn.setFont(new Font("Segoe UI", Font.BOLD, 12));
        btn.setOpaque(true);
        btn.setFocusPainted(false);
        btn.setBorder(BorderFactory.createEmptyBorder(6, 14, 6, 14));
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
    }

    private void updateClock() {
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        clockLabel.setText(NetworkUtils.getLocalHostInfo() + "  |  " + ts);
    }

    private JComboBox<NetworkUtils.InterfaceItem> createInterfaceCombo() {
        JComboBox<NetworkUtils.InterfaceItem> combo = new JComboBox<>();
        reloadInterfaces(combo, true);
        return combo;
    }

    private void reloadInterfaces(JComboBox<NetworkUtils.InterfaceItem> combo, boolean includeLoopback) {
        combo.removeAllItems();
        try {
            List<NetworkUtils.InterfaceItem> items = NetworkUtils.listMulticastInterfaces(includeLoopback);
            for (NetworkUtils.InterfaceItem item : items) {
                combo.addItem(item);
            }
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "Lỗi liệt kê card mạng: " + e.getMessage());
        }
    }

    // ==================== TAB 1: MULTICAST SENDER ====================

    private JPanel createSenderTab() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(new EmptyBorder(10, 10, 10, 10));

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(new TitledBorder("Cấu hình Bên Gửi (Sender)"));
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(4, 6, 4, 6);
        g.fill = GridBagConstraints.HORIZONTAL;

        JComboBox<NetworkUtils.InterfaceItem> nicCombo = createInterfaceCombo();
        JTextField fileField = new JTextField("test_data/sample_20mb.bin");
        JButton browseBtn = new JButton("Chọn tệp...");
        JButton gen20MbBtn = new JButton("Tạo tệp 20 MB");

        JTextField groupIpField = new JTextField(ProtocolConfig.DEFAULT_MULTICAST_IP, 12);
        JTextField mcastPortField = new JTextField(String.valueOf(ProtocolConfig.DEFAULT_MULTICAST_PORT), 6);
        JTextField unicastPortField = new JTextField(String.valueOf(ProtocolConfig.DEFAULT_UNICAST_PORT), 6);
        JTextField magicField = new JTextField(ProtocolConfig.DEFAULT_MAGIC, 6);
        JSpinner ttlSpin = new JSpinner(new SpinnerNumberModel(ProtocolConfig.DEFAULT_TTL, 0, 32, 1));
        JSpinner chunkSpin = new JSpinner(new SpinnerNumberModel(ProtocolConfig.DEFAULT_CHUNK_SIZE, 256, 1024, 64));
        JSpinner rateSpin = new JSpinner(new SpinnerNumberModel(2000, 50, 50000, 250));
        JSpinner roundsSpin = new JSpinner(new SpinnerNumberModel(10, 1, 100, 1));
        JCheckBox nackCheck = new JCheckBox("Bật NACK (Unicast phát bù khối thiếu)", true);

        // Row 0: Card mạng
        g.gridx = 0; g.gridy = 0; g.weightx = 0; form.add(new JLabel("Card mạng (NIC):"), g);
        g.gridx = 1; g.gridwidth = 4; g.weightx = 1; form.add(nicCombo, g);
        JButton refreshNic = new JButton("Làm mới NIC");
        refreshNic.addActionListener(e -> reloadInterfaces(nicCombo, true));
        g.gridx = 5; g.gridwidth = 1; g.weightx = 0; form.add(refreshNic, g);

        // Row 1: Tệp nguồn
        g.gridx = 0; g.gridy = 1; g.weightx = 0; form.add(new JLabel("Tệp cần phân phối:"), g);
        g.gridx = 1; g.gridwidth = 3; g.weightx = 1; form.add(fileField, g);
        g.gridx = 4; g.gridwidth = 1; g.weightx = 0; form.add(browseBtn, g);
        g.gridx = 5; form.add(gen20MbBtn, g);

        // Row 2: Tham số mạng
        g.gridx = 0; g.gridy = 2; form.add(new JLabel("Nhóm Multicast:"), g);
        g.gridx = 1; g.weightx = 0.3; form.add(groupIpField, g);
        g.gridx = 2; g.weightx = 0; form.add(new JLabel("Cổng Multicast:"), g);
        g.gridx = 3; g.weightx = 0.2; form.add(mcastPortField, g);
        g.gridx = 4; g.weightx = 0; form.add(new JLabel("Cổng NACK Unicast:"), g);
        g.gridx = 5; g.weightx = 0.2; form.add(unicastPortField, g);

        // Row 3: Định danh, TTL, ChunkSize
        g.gridx = 0; g.gridy = 3; g.weightx = 0; form.add(new JLabel("Mã định danh (4B):"), g);
        g.gridx = 1; form.add(magicField, g);
        g.gridx = 2; form.add(new JLabel("TTL (0=local, 1=LAN):"), g);
        g.gridx = 3; form.add(ttlSpin, g);
        g.gridx = 4; form.add(new JLabel("Kích thước khối (B):"), g);
        g.gridx = 5; form.add(chunkSpin, g);

        // Row 4: Tốc độ, số vòng, NACK
        g.gridx = 0; g.gridy = 4; form.add(new JLabel("Tốc độ (gói/giây):"), g);
        g.gridx = 1; form.add(rateSpin, g);
        g.gridx = 2; form.add(new JLabel("Số vòng tối đa:"), g);
        g.gridx = 3; form.add(roundsSpin, g);
        g.gridx = 4; g.gridwidth = 2; form.add(nackCheck, g);

        // Progress & Controls
        JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        JLabel statsLbl = new JLabel("Trạng thái: Chờ phát tệp");
        statsLbl.setFont(new Font("Segoe UI", Font.BOLD, 12));

        JButton startBtn = new JButton("Bắt đầu phát (Start)");
        stylePrimaryButton(startBtn, new Color(28, 125, 62));
        JButton stopBtn = new JButton("Dừng (Stop)");
        stopBtn.setEnabled(false);

        JTextArea logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font("Consolas", Font.PLAIN, 12));

        JPanel ctrlPanel = new JPanel(new BorderLayout(8, 6));
        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        btnPanel.add(startBtn);
        btnPanel.add(stopBtn);
        JButton clearLogBtn = new JButton("Xóa log");
        clearLogBtn.addActionListener(e -> logArea.setText(""));
        btnPanel.add(clearLogBtn);
        ctrlPanel.add(btnPanel, BorderLayout.NORTH);
        ctrlPanel.add(progressBar, BorderLayout.CENTER);
        ctrlPanel.add(statsLbl, BorderLayout.SOUTH);

        JPanel topWrap = new JPanel(new BorderLayout(6, 6));
        topWrap.add(form, BorderLayout.NORTH);
        topWrap.add(ctrlPanel, BorderLayout.SOUTH);

        root.add(topWrap, BorderLayout.NORTH);
        root.add(new JScrollPane(logArea), BorderLayout.CENTER);

        browseBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(new File("."));
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                fileField.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });

        gen20MbBtn.addActionListener(e -> {
            gen20MbBtn.setEnabled(false);
            new Thread(() -> {
                try {
                    File out = new File("test_data/sample_20mb.bin");
                    String sha = TestTools.generateTestFile(out, 20);
                    SwingUtilities.invokeLater(() -> {
                        fileField.setText(out.getAbsolutePath());
                        logArea.append("[" + NetworkUtils.nowTimestamp() + "] Đã tạo tệp mẫu 20 MB: "
                                + out.getAbsolutePath() + "\n    SHA-256: " + sha + "\n");
                        gen20MbBtn.setEnabled(true);
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        JOptionPane.showMessageDialog(this, "Lỗi tạo tệp: " + ex.getMessage());
                        gen20MbBtn.setEnabled(true);
                    });
                }
            }).start();
        });

        startBtn.addActionListener(e -> {
            try {
                ProtocolConfig cfg = new ProtocolConfig();
                cfg.setMulticastIp(groupIpField.getText().trim());
                cfg.setMulticastPort(Integer.parseInt(mcastPortField.getText().trim()));
                cfg.setUnicastPort(Integer.parseInt(unicastPortField.getText().trim()));
                cfg.setMagic(magicField.getText().trim());
                cfg.setTtl((Integer) ttlSpin.getValue());
                cfg.setChunkSize((Integer) chunkSpin.getValue());
                cfg.setPacketsPerSec((Integer) rateSpin.getValue());
                cfg.setMaxRounds((Integer) roundsSpin.getValue());
                cfg.setNackEnabled(nackCheck.isSelected());

                NetworkUtils.InterfaceItem item = (NetworkUtils.InterfaceItem) nicCombo.getSelectedItem();
                NetworkInterface nif = item != null ? item.networkInterface : null;
                File f = new File(fileField.getText().trim());
                if (!f.exists()) {
                    JOptionPane.showMessageDialog(this, "Tệp không tồn tại! Hãy chọn tệp hoặc bấm 'Tạo tệp 20 MB'.");
                    return;
                }

                startBtn.setEnabled(false);
                stopBtn.setEnabled(true);
                progressBar.setValue(0);

                activeSender = new MulticastFileSender(cfg, nif, f, new MulticastFileSender.Listener() {
                    @Override
                    public void onLog(String message) {
                        SwingUtilities.invokeLater(() -> {
                            logArea.append(message + "\n");
                            logArea.setCaretPosition(logArea.getDocument().getLength());
                        });
                    }

                    @Override
                    public void onProgress(int round, int sentInRound, int totalInRound, long totalPacketsSent,
                                           double actualPps, long nackChunksReceived, boolean repairRound) {
                        SwingUtilities.invokeLater(() -> {
                            int pct = totalInRound > 0 ? (int) (sentInRound * 100L / totalInRound) : 0;
                            progressBar.setValue(pct);
                            progressBar.setString(String.format("Vòng %d (%s): %d/%d (%d%%)",
                                    round, repairRound ? "NACK Bù" : "Carousel", sentInRound, totalInRound, pct));
                            statsLbl.setText(String.format("Tổng gói phát: %d | Tốc độ thực: %.0f gói/giây | NACK gom: %d khối",
                                    totalPacketsSent, actualPps, nackChunksReceived));
                        });
                    }

                    @Override
                    public void onFinished(MulticastFileSender.SendSummary summary) {
                        SwingUtilities.invokeLater(() -> {
                            startBtn.setEnabled(true);
                            stopBtn.setEnabled(false);
                            statsLbl.setText(String.format("Hoàn tất: %d vòng | %d gói DATA (%d bù) | %d ms | %.2f Mbps",
                                    summary.roundsExecuted, summary.totalDataPacketsSent,
                                    summary.totalRepairPacketsSent, summary.elapsedMs, summary.avgMbps));
                        });
                    }
                });
                activeSender.start();
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "Lỗi cấu hình Sender: " + ex.getMessage());
            }
        });

        stopBtn.addActionListener(e -> {
            if (activeSender != null) activeSender.stop();
        });

        return root;
    }

    // ==================== TAB 2: MULTICAST RECEIVER ====================

    private JPanel createReceiverTab() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(new EmptyBorder(10, 10, 10, 10));

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(new TitledBorder("Cấu hình Bên Nhận (Receiver)"));
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(4, 6, 4, 6);
        g.fill = GridBagConstraints.HORIZONTAL;

        JComboBox<NetworkUtils.InterfaceItem> nicCombo = createInterfaceCombo();
        JTextField outDirField = new JTextField("received_files");
        JButton browseDirBtn = new JButton("Chọn thư mục...");
        JTextField groupIpField = new JTextField(ProtocolConfig.DEFAULT_MULTICAST_IP, 12);
        JTextField mcastPortField = new JTextField(String.valueOf(ProtocolConfig.DEFAULT_MULTICAST_PORT), 6);
        JTextField magicField = new JTextField(ProtocolConfig.DEFAULT_MAGIC, 6);
        JCheckBox nackCheck = new JCheckBox("Bật NACK (gửi dải khối thiếu qua Unicast)", true);
        JSpinner appDropSpin = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 50.0, 5.0));

        g.gridx = 0; g.gridy = 0; g.weightx = 0; form.add(new JLabel("Card mạng (NIC):"), g);
        g.gridx = 1; g.gridwidth = 4; g.weightx = 1; form.add(nicCombo, g);
        JButton refreshNic = new JButton("Làm mới NIC");
        refreshNic.addActionListener(e -> reloadInterfaces(nicCombo, true));
        g.gridx = 5; g.gridwidth = 1; g.weightx = 0; form.add(refreshNic, g);

        g.gridx = 0; g.gridy = 1; form.add(new JLabel("Thư mục lưu tệp:"), g);
        g.gridx = 1; g.gridwidth = 4; g.weightx = 1; form.add(outDirField, g);
        g.gridx = 5; g.gridwidth = 1; g.weightx = 0; form.add(browseDirBtn, g);

        g.gridx = 0; g.gridy = 2; form.add(new JLabel("Nhóm Multicast:"), g);
        g.gridx = 1; g.weightx = 0.3; form.add(groupIpField, g);
        g.gridx = 2; g.weightx = 0; form.add(new JLabel("Cổng Multicast:"), g);
        g.gridx = 3; g.weightx = 0.2; form.add(mcastPortField, g);
        g.gridx = 4; g.weightx = 0; form.add(new JLabel("Mã định danh (4B):"), g);
        g.gridx = 5; g.weightx = 0.2; form.add(magicField, g);

        g.gridx = 0; g.gridy = 3; g.gridwidth = 3; form.add(nackCheck, g);
        g.gridx = 3; g.gridwidth = 2; form.add(new JLabel("Bỏ gói thử NACK (% - để 0 khi dùng clumsy):"), g);
        g.gridx = 5; g.gridwidth = 1; form.add(appDropSpin, g);

        JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        JLabel statsLbl = new JLabel("Tiến độ: 0% | Thiếu: 0 khối | Trùng: 0 | Sai định danh: 0 | NACK: 0");
        statsLbl.setFont(new Font("Segoe UI", Font.BOLD, 12));
        JLabel shaLbl = new JLabel("SHA-256: Chưa kiểm tra");
        shaLbl.setFont(new Font("Consolas", Font.BOLD, 12));

        JButton startBtn = new JButton("Tham gia nhóm & Nhận tệp");
        stylePrimaryButton(startBtn, new Color(24, 92, 170));
        JButton stopBtn = new JButton("Rời nhóm & Dừng");
        stopBtn.setEnabled(false);

        JTextArea logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font("Consolas", Font.PLAIN, 12));

        JPanel infoPanel = new JPanel(new GridLayout(3, 1, 4, 4));
        infoPanel.add(progressBar);
        infoPanel.add(statsLbl);
        infoPanel.add(shaLbl);

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        btnPanel.add(startBtn);
        btnPanel.add(stopBtn);
        JButton clearBtn = new JButton("Xóa log");
        clearBtn.addActionListener(e -> logArea.setText(""));
        btnPanel.add(clearBtn);

        JPanel topWrap = new JPanel(new BorderLayout(6, 6));
        topWrap.add(form, BorderLayout.NORTH);
        topWrap.add(btnPanel, BorderLayout.CENTER);
        topWrap.add(infoPanel, BorderLayout.SOUTH);

        root.add(topWrap, BorderLayout.NORTH);
        root.add(new JScrollPane(logArea), BorderLayout.CENTER);

        browseDirBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(new File("."));
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                outDirField.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });

        startBtn.addActionListener(e -> {
            try {
                ProtocolConfig cfg = new ProtocolConfig();
                cfg.setMulticastIp(groupIpField.getText().trim());
                cfg.setMulticastPort(Integer.parseInt(mcastPortField.getText().trim()));
                cfg.setMagic(magicField.getText().trim());
                cfg.setNackEnabled(nackCheck.isSelected());

                NetworkUtils.InterfaceItem item = (NetworkUtils.InterfaceItem) nicCombo.getSelectedItem();
                NetworkInterface nif = item != null ? item.networkInterface : null;
                File outDir = new File(outDirField.getText().trim());

                startBtn.setEnabled(false);
                stopBtn.setEnabled(true);
                progressBar.setValue(0);
                shaLbl.setForeground(Color.DARK_GRAY);
                shaLbl.setText("SHA-256: Đang chờ nhận đủ khối...");

                activeReceiver = new MulticastFileReceiver(cfg, nif, outDir, new MulticastFileReceiver.Listener() {
                    @Override
                    public void onLog(String message) {
                        SwingUtilities.invokeLater(() -> {
                            logArea.append(message + "\n");
                            logArea.setCaretPosition(logArea.getDocument().getLength());
                        });
                    }

                    @Override
                    public void onStats(MulticastFileReceiver.ReceiverStats st) {
                        SwingUtilities.invokeLater(() -> {
                            int pct = (int) Math.round(st.getProgressPercent());
                            progressBar.setValue(pct);
                            progressBar.setString(String.format("%.2f%% (%d / %d khối)",
                                    st.getProgressPercent(), st.receivedChunks, st.totalChunks));
                            statsLbl.setText(String.format(
                                    "Thiếu: %d khối | Vòng: %d | Trùng: %d | Sai định danh: %d | NACK: %d | Mất vòng 1: %.2f%%",
                                    st.missingChunks, st.maxRoundSeen, st.duplicatePackets,
                                    st.invalidPackets, st.nackPacketsSent, st.estimatedRound1LossPercent));
                        });
                    }

                    @Override
                    public void onCompleted(MulticastFileReceiver.ReceiverStats st, File savedFile, boolean match) {
                        SwingUtilities.invokeLater(() -> {
                            startBtn.setEnabled(true);
                            stopBtn.setEnabled(false);
                            shaLbl.setForeground(match ? new Color(0, 128, 0) : Color.RED);
                            shaLbl.setText(match
                                    ? "SHA-256: KHỚP 100% (" + st.actualSha256 + ") | Thời gian: " + st.elapsedMs + " ms"
                                    : "SHA-256: KHÔNG KHỚP! (" + st.actualSha256 + ")");
                        });
                    }
                });
                activeReceiver.setSimulatedAppDropPercent(((Number) appDropSpin.getValue()).doubleValue());
                activeReceiver.start();
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "Lỗi Receiver: " + ex.getMessage());
            }
        });

        stopBtn.addActionListener(e -> {
            if (activeReceiver != null) activeReceiver.stop();
            startBtn.setEnabled(true);
            stopBtn.setEnabled(false);
        });

        return root;
    }

    // ==================== TAB 3: SO SÁNH TCP ====================

    private JPanel createTcpTab() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(new EmptyBorder(10, 10, 10, 10));

        JTextArea logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font("Consolas", Font.PLAIN, 12));

        // Panel TCP Receiver
        JPanel rxPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        rxPanel.setBorder(new TitledBorder("A. Máy nhận TCP (chạy trên từng máy nhận)"));
        JTextField rxPortField = new JTextField(String.valueOf(ProtocolConfig.DEFAULT_UNICAST_PORT), 6);
        JTextField rxDirField = new JTextField("received_tcp", 18);
        JButton rxStartBtn = new JButton("Bật TCP Receiver");
        JButton rxStopBtn = new JButton("Dừng TCP Receiver");
        rxStopBtn.setEnabled(false);
        rxPanel.add(new JLabel("Cổng TCP:")); rxPanel.add(rxPortField);
        rxPanel.add(new JLabel("Thư mục lưu:")); rxPanel.add(rxDirField);
        rxPanel.add(rxStartBtn); rxPanel.add(rxStopBtn);

        // Panel TCP Sender
        JPanel txPanel = new JPanel(new GridBagLayout());
        txPanel.setBorder(new TitledBorder("B. Máy gửi TCP tuần tự tới 1, 2, 3+ máy"));
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(4, 6, 4, 6);
        g.fill = GridBagConstraints.HORIZONTAL;

        JTextField fileField = new JTextField("test_data/sample_20mb.bin", 30);
        JButton browseBtn = new JButton("Chọn tệp...");
        JTextField targetsField = new JTextField("127.0.0.1:5071", 40);
        JButton txStartBtn = new JButton("Gửi tuần tự TCP & Đo thời gian");

        g.gridx = 0; g.gridy = 0; txPanel.add(new JLabel("Tệp gửi:"), g);
        g.gridx = 1; g.weightx = 1; txPanel.add(fileField, g);
        g.gridx = 2; g.weightx = 0; txPanel.add(browseBtn, g);

        g.gridx = 0; g.gridy = 1; txPanel.add(new JLabel("Danh sách IP:cổng (cách bằng dấu phẩy):"), g);
        g.gridx = 1; g.weightx = 1; txPanel.add(targetsField, g);
        g.gridx = 2; g.weightx = 0; txPanel.add(txStartBtn, g);

        JPanel northWrap = new JPanel(new BorderLayout(6, 6));
        northWrap.add(rxPanel, BorderLayout.NORTH);
        northWrap.add(txPanel, BorderLayout.SOUTH);

        root.add(northWrap, BorderLayout.NORTH);
        root.add(new JScrollPane(logArea), BorderLayout.CENTER);

        TcpBenchmark.LogCallback cb = msg -> SwingUtilities.invokeLater(() -> {
            logArea.append(msg + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });

        rxStartBtn.addActionListener(e -> {
            int port = Integer.parseInt(rxPortField.getText().trim());
            activeTcpReceiver = new TcpBenchmark.TcpReceiver(port, new File(rxDirField.getText().trim()), cb);
            activeTcpReceiver.start();
            rxStartBtn.setEnabled(false);
            rxStopBtn.setEnabled(true);
        });

        rxStopBtn.addActionListener(e -> {
            if (activeTcpReceiver != null) activeTcpReceiver.stop();
            rxStartBtn.setEnabled(true);
            rxStopBtn.setEnabled(false);
        });

        browseBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(new File("."));
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                fileField.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });

        txStartBtn.addActionListener(e -> {
            File f = new File(fileField.getText().trim());
            if (!f.exists()) {
                JOptionPane.showMessageDialog(this, "Tệp không tồn tại!");
                return;
            }
            List<String> targets = Arrays.asList(targetsField.getText().split(","));
            txStartBtn.setEnabled(false);
            new Thread(() -> {
                try {
                    TcpBenchmark.sendSequentially(f, targets, ProtocolConfig.DEFAULT_UNICAST_PORT, cb);
                } catch (Exception ex) {
                    cb.onLog("LỖI TCP Sender: " + ex.getMessage());
                } finally {
                    SwingUtilities.invokeLater(() -> txStartBtn.setEnabled(true));
                }
            }).start();
        });

        return root;
    }

    // ==================== TAB 4: CÔNG CỤ KIỂM THỬ ====================

    private JPanel createToolsTab() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(new EmptyBorder(10, 10, 10, 10));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 8));
        actions.setBorder(new TitledBorder("Công cụ kiểm thử nhanh"));
        JComboBox<NetworkUtils.InterfaceItem> nicCombo = createInterfaceCombo();
        JButton sendInvalidBtn = new JButton("Gửi 5 gói sai định danh (M991) vào 239.255.7.1:5070");
        actions.add(new JLabel("Card mạng:"));
        actions.add(nicCombo);
        actions.add(sendInvalidBtn);

        JTextArea infoArea = new JTextArea();
        infoArea.setEditable(false);
        infoArea.setFont(new Font("Consolas", Font.PLAIN, 12));
        infoArea.setText(
                "=== BỘ LỆNH HỖ TRỢ KIỂM THỬ & DEMO NHÓM 07 (BT03) ===\n\n" +
                "1. Mở tường lửa Windows (PowerShell quyền Administrator):\n" +
                "   netsh advfirewall firewall add rule name=\"BAI08-M07-UDP-MCAST\" dir=in action=allow protocol=UDP localport=5070\n" +
                "   netsh advfirewall firewall add rule name=\"BAI08-M07-UDP-NACK\"  dir=in action=allow protocol=UDP localport=5071\n" +
                "   netsh advfirewall firewall add rule name=\"BAI08-M07-TCP-BENCH\" dir=in action=allow protocol=TCP localport=5071\n\n" +
                "2. Kiểm tra máy đã tham gia nhóm 239.255.7.1 (Windows):\n" +
                "   netsh interface ipv4 show joins\n\n" +
                "3. Bộ lọc Wireshark cho Nhóm 07:\n" +
                "   - Xem gói dữ liệu multicast : ip.dst == 239.255.7.1 && udp.port == 5070\n" +
                "   - Xem gói NACK unicast      : udp.port == 5071\n" +
                "   - Xem gói IGMP join/leave   : igmp\n\n" +
                "4. Cấu hình clumsy (chạy quyền Administrator trên MÁY NHẬN) - Tỉ lệ riêng Nhóm 07 = 10%:\n" +
                "   - Filter : udp.DstPort == 5070\n" +
                "   - Tick   : Drop -> Chance(%) = 10.0\n" +
                "   - Bấm Start trước khi phát, đo xong bấm Stop.\n"
        );

        sendInvalidBtn.addActionListener(e -> {
            try {
                NetworkUtils.InterfaceItem item = (NetworkUtils.InterfaceItem) nicCombo.getSelectedItem();
                NetworkInterface nif = item != null ? item.networkInterface : null;
                TestTools.sendInvalidMagicPackets(ProtocolConfig.DEFAULT_MULTICAST_IP,
                        ProtocolConfig.DEFAULT_MULTICAST_PORT, nif, "M991", 5);
                infoArea.append("\n[" + NetworkUtils.nowTimestamp()
                        + "] Đã gửi 5 gói sai định danh (M991) vào 239.255.7.1:5070. Kiểm tra tab Receiver & logs/invalid_packets.log!\n");
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "Lỗi gửi gói sai định danh: " + ex.getMessage());
            }
        });

        root.add(actions, BorderLayout.NORTH);
        root.add(new JScrollPane(infoArea), BorderLayout.CENTER);
        return root;
    }

    // ==================== ENTRY POINT (GUI & CLI) ====================

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "--cli".equalsIgnoreCase(args[0])) {
            runCli(args);
            return;
        }
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {}
        SwingUtilities.invokeLater(() -> new MainApp().setVisible(true));
    }

    private static void runCli(String[] args) throws Exception {
        if (args.length < 2) {
            printCliUsage();
            return;
        }
        String cmd = args[1].toLowerCase();
        switch (cmd) {
            case "interfaces" -> {
                System.out.println("=== Danh sách card mạng hỗ trợ Multicast ===");
                for (NetworkUtils.InterfaceItem it : NetworkUtils.listMulticastInterfaces(true)) {
                    System.out.println("  " + it);
                }
            }
            case "genfile" -> {
                File out = new File(args.length > 2 ? args[2] : "test_data/sample_20mb.bin");
                int mb = args.length > 3 ? Integer.parseInt(args[3]) : 20;
                String sha = TestTools.generateTestFile(out, mb);
                System.out.printf("Đã tạo %s (%d MB) | SHA-256: %s%n", out.getPath(), mb, sha);
            }
            case "send-invalid" -> {
                NetworkInterface nif = NetworkUtils.findInterface(getArg(args, "--nic", "auto"));
                String wrong = getArg(args, "--wrong", "M991");
                int count = Integer.parseInt(getArg(args, "--count", "5"));
                String group = getArg(args, "--group", ProtocolConfig.DEFAULT_MULTICAST_IP);
                int port = Integer.parseInt(getArg(args, "--port", String.valueOf(ProtocolConfig.DEFAULT_MULTICAST_PORT)));
                TestTools.sendInvalidMagicPackets(group, port, nif, wrong, count);
                System.out.printf("Đã gửi %d gói sai định danh '%s' vào %s:%d%n", count, wrong, group, port);
            }
            case "send" -> {
                File f = new File(args[2]);
                ProtocolConfig cfg = parseConfigArgs(args);
                NetworkInterface nif = NetworkUtils.findInterface(getArg(args, "--nic", "auto"));
                MulticastFileSender sender = new MulticastFileSender(cfg, nif, f, new MulticastFileSender.Listener() {
                    @Override public void onLog(String m) { System.out.println(m); }
                    @Override public void onProgress(int r, int s, int t, long tot, double pps, long nk, boolean rep) {}
                    @Override public void onFinished(MulticastFileSender.SendSummary sum) {
                        System.out.printf("SUMMARY_TX|rounds=%d|pkts=%d|repair=%d|ms=%d|mbps=%.2f|csv=%s%n",
                                sum.roundsExecuted, sum.totalDataPacketsSent, sum.totalRepairPacketsSent,
                                sum.elapsedMs, sum.avgMbps, sum.csvLogPath);
                    }
                });
                sender.start();
                sender.join();
            }
            case "recv" -> {
                File outDir = new File(args.length > 2 ? args[2] : "received_files");
                ProtocolConfig cfg = parseConfigArgs(args);
                NetworkInterface nif = NetworkUtils.findInterface(getArg(args, "--nic", "auto"));
                double dropPct = Double.parseDouble(getArg(args, "--drop", "0"));
                MulticastFileReceiver receiver = new MulticastFileReceiver(cfg, nif, outDir, new MulticastFileReceiver.Listener() {
                    @Override public void onLog(String m) { System.out.println(m); }
                    @Override public void onStats(MulticastFileReceiver.ReceiverStats st) {}
                    @Override public void onCompleted(MulticastFileReceiver.ReceiverStats st, File savedFile, boolean match) {
                        System.out.printf("SUMMARY_RX|file=%s|ms=%d|rounds=%d|dup=%d|invalid=%d|nack=%d|loss1=%.2f%%|sha256=%s|csv=%s%n",
                                savedFile.getName(), st.elapsedMs, st.maxRoundSeen, st.duplicatePackets,
                                st.invalidPackets, st.nackPacketsSent, st.estimatedRound1LossPercent,
                                match ? "MATCH" : "MISMATCH", st.csvLogPath);
                    }
                });
                receiver.setSimulatedAppDropPercent(dropPct);
                receiver.start();
                receiver.join();
            }
            case "tcp-recv" -> {
                File outDir = new File(args.length > 2 ? args[2] : "received_tcp");
                int port = Integer.parseInt(getArg(args, "--port", String.valueOf(ProtocolConfig.DEFAULT_UNICAST_PORT)));
                TcpBenchmark.TcpReceiver rx = new TcpBenchmark.TcpReceiver(port, outDir, System.out::println);
                rx.start();
                System.out.println("Nhấn Ctrl+C để dừng TCP Receiver...");
                Thread.sleep(Long.MAX_VALUE);
            }
            case "tcp-send" -> {
                File f = new File(args[2]);
                List<String> targets = Arrays.asList(args[3].split(","));
                int defPort = Integer.parseInt(getArg(args, "--port", String.valueOf(ProtocolConfig.DEFAULT_UNICAST_PORT)));
                TcpBenchmark.TcpBatchSummary sum = TcpBenchmark.sendSequentially(f, targets, defPort, System.out::println);
                System.out.printf("SUMMARY_TCP|clients=%d|total_ms=%d|csv=%s%n",
                        sum.results.size(), sum.totalElapsedMs, sum.csvPath);
            }
            default -> printCliUsage();
        }
    }

    private static ProtocolConfig parseConfigArgs(String[] args) {
        ProtocolConfig cfg = new ProtocolConfig();
        cfg.setMulticastIp(getArg(args, "--group", ProtocolConfig.DEFAULT_MULTICAST_IP));
        cfg.setMulticastPort(Integer.parseInt(getArg(args, "--port", String.valueOf(ProtocolConfig.DEFAULT_MULTICAST_PORT))));
        cfg.setUnicastPort(Integer.parseInt(getArg(args, "--unicast", String.valueOf(ProtocolConfig.DEFAULT_UNICAST_PORT))));
        cfg.setMagic(getArg(args, "--magic", ProtocolConfig.DEFAULT_MAGIC));
        cfg.setTtl(Integer.parseInt(getArg(args, "--ttl", String.valueOf(ProtocolConfig.DEFAULT_TTL))));
        cfg.setPacketsPerSec(Integer.parseInt(getArg(args, "--rate", "2000")));
        cfg.setMaxRounds(Integer.parseInt(getArg(args, "--rounds", "10")));
        cfg.setNackEnabled(!"off".equalsIgnoreCase(getArg(args, "--nack", "on")));
        return cfg;
    }

    private static String getArg(String[] args, String flag, String defVal) {
        for (int i = 0; i < args.length - 1; i++) {
            if (flag.equalsIgnoreCase(args[i])) return args[i + 1];
        }
        return defVal;
    }

    private static void printCliUsage() {
        System.out.println("Cách dùng CLI (Nhóm 07 - BT03):");
        System.out.println("  --cli interfaces");
        System.out.println("  --cli genfile <duong_dan> <sizeMB>");
        System.out.println("  --cli send <file> [--nic <name|ip>] [--rate <pps>] [--rounds <n>] [--nack on|off] [--ttl <1>]");
        System.out.println("  --cli recv <outDir> [--nic <name|ip>] [--nack on|off] [--drop <0>]");
        System.out.println("  --cli send-invalid [--nic <name|ip>] [--wrong <M991>] [--count <5>]");
        System.out.println("  --cli tcp-recv <outDir> [--port <5071>]");
        System.out.println("  --cli tcp-send <file> <ip1:5071,ip2:5071,ip3:5071>");
    }
}
