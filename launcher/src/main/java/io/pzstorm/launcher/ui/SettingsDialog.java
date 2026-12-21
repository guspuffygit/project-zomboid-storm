package io.pzstorm.launcher.ui;

import io.pzstorm.launcher.ClientMods;
import io.pzstorm.launcher.GameMemory;
import io.pzstorm.launcher.LauncherConfig;
import io.pzstorm.launcher.VulkanProbe;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;

/** Global launcher settings. Empty fields mean auto-detect; hints show the result. */
public final class SettingsDialog extends JDialog {

    private final JTextField gameDir = new JTextField(36);
    private final JTextField jvmPath = new JTextField(36);
    private final JTextField bootstrapDir = new JTextField(36);
    private final JCheckBox clientPerfFixes =
            new JCheckBox("Experimental client performance fixes");
    private final JCheckBox lazyTileLoading = new JCheckBox("Lazy tile loading (experimental)");
    private final JCheckBox vulkanRenderer = new JCheckBox("Vulkan renderer");
    private final JLabel vulkanHint = new JLabel("Checking the graphics card ...");
    private final JCheckBox skipMenus = new JCheckBox("Skip menus");
    private final JCheckBox autoMemory = new JCheckBox("Automatic");
    private final JSpinner memoryGb =
            new JSpinner(
                    new SpinnerNumberModel(
                            8, GameMemory.MANUAL_MIN_GB, GameMemory.MANUAL_MAX_GB, 1));
    private final JTextArea globalVmArgs = new JTextArea(4, 36);
    private final JTextArea globalGameArgs = new JTextArea(3, 36);
    private final JTextArea clientMods = new JTextArea(3, 36);
    private boolean accepted;
    private boolean vulkanProbed;

    private SettingsDialog(Window owner, LauncherConfig config) {
        super(owner, "Settings", ModalityType.APPLICATION_MODAL);
        gameDir.setText(config.gameDir);
        jvmPath.setText(config.jvmPath);
        bootstrapDir.setText(config.bootstrapDir);
        clientPerfFixes.setSelected(config.clientPerfFixes);
        clientPerfFixes.setToolTipText(
                "Passes -Dstorm.experimental.clientperf=true to the game (default on)");
        lazyTileLoading.setSelected(config.lazyTileLoading);
        lazyTileLoading.setToolTipText(
                "Loads tile textures when they first come into view instead of all at join."
                        + " Cuts memory on servers with many tile mods; tiles can pop in for a"
                        + " moment. Passes -Dstorm.experimental.lazytiles=true (default on)");
        vulkanRenderer.setSelected(config.vulkanRenderer);
        vulkanRenderer.setEnabled(false);
        vulkanRenderer.setToolTipText(
                "Draws the game with Vulkan instead of OpenGL. The launcher downloads the"
                        + " renderer mod from the Workshop at the next start and loads it on"
                        + " every server, whether or not the server lists it (default off)");
        skipMenus.setSelected(config.skipMenus);
        skipMenus.setToolTipText(
                "Boot straight to the main menu — skips the photosensitivity warning, logo"
                        + " screens and terms of service (default on)");
        int autoGb = GameMemory.autoGb();
        if (autoGb > 0) {
            autoMemory.setText("Automatic (" + autoGb + " GB)");
        } else if (GameMemory.totalSystemBytes() > 0) {
            autoMemory.setText("Automatic (game default)");
        }
        autoMemory.setToolTipText(
                "Half of system RAM + 1 GB, up to "
                        + GameMemory.AUTO_MAX_GB
                        + " GB — always leaving "
                        + GameMemory.NATIVE_HEADROOM_GB
                        + " GB of RAM for the game's native side and the OS."
                        + " The full amount is claimed at launch, so a size the"
                        + " machine cannot back fails at startup, not mid-game");
        autoMemory.setSelected(config.autoMemory);
        autoMemory.addActionListener(e -> memoryGb.setEnabled(!autoMemory.isSelected()));
        memoryGb.setValue(GameMemory.clampManualGb(config.memoryGb));
        memoryGb.setEnabled(!config.autoMemory);
        globalVmArgs.setText(String.join("\n", config.globalVmArgs));
        globalGameArgs.setText(String.join("\n", config.globalGameArgs));
        clientMods.setText(String.join("\n", config.clientMods));
        clientMods.setToolTipText(
                "Storm mods that load on your client on every server and on a plain start,"
                        + " whether or not the server lists them. The launcher downloads each"
                        + " Workshop item at the next start.");
        globalGameArgs.setToolTipText(
                "Passed to the game's main(), after the JVM args — e.g."
                        + " -debuglog=ModelManager,Shader,Clothing");

        Path detectedGame = config.resolveGameDir();
        Path detectedJvm = config.resolveJvm(detectedGame);
        Path detectedBootstrap = config.resolveBootstrapDir(detectedGame);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBackground(StormTheme.BG);
        form.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        int row = 0;
        row = addRow(form, row, "Game directory", withBrowse(gameDir, true));
        row = addHint(form, row, detectedGame, "game install");
        row = addRow(form, row, "JVM", withBrowse(jvmPath, false));
        row = addHint(form, row, detectedJvm, "JVM");
        row = addRow(form, row, "Storm bootstrap dir", withBrowse(bootstrapDir, true));
        row = addHint(form, row, detectedBootstrap, "Storm bootstrap");
        row = addRow(form, row, null, clientPerfFixes);
        row = addRow(form, row, null, lazyTileLoading);
        row = addRow(form, row, null, vulkanRenderer);
        row = addHintLabel(form, row, vulkanHint, true);
        row = addRow(form, row, null, skipMenus);
        JPanel memoryRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        memoryRow.setOpaque(false);
        memoryRow.add(autoMemory);
        memoryRow.add(memoryGb);
        memoryRow.add(new JLabel("GB"));
        row = addRow(form, row, "Game memory", memoryRow);
        row = addHintText(form, row, memoryHint(autoGb), GameMemory.totalSystemBytes() > 0);
        JScrollPane argsScroll = new JScrollPane(globalVmArgs);
        argsScroll.setBorder(BorderFactory.createLineBorder(StormTheme.BORDER));
        row = addRow(form, row, "Global JVM args", argsScroll);
        row =
                addRow(
                        form,
                        row,
                        null,
                        dimLabel(
                                "<html><i>One arg per line; an explicit -Xmx here overrides Game"
                                        + " memory. Empty path fields auto-detect.</i></html>"));
        JScrollPane gameArgsScroll = new JScrollPane(globalGameArgs);
        gameArgsScroll.setBorder(BorderFactory.createLineBorder(StormTheme.BORDER));
        row = addRow(form, row, "Global game args", gameArgsScroll);
        row =
                addRow(
                        form,
                        row,
                        null,
                        dimLabel(
                                "<html><i>One arg per line, passed to the game itself, e.g."
                                        + " -debuglog=ModelManager,Shader,Clothing</i></html>"));

        JScrollPane clientModsScroll = new JScrollPane(clientMods);
        clientModsScroll.setBorder(BorderFactory.createLineBorder(StormTheme.BORDER));
        row = addRow(form, row, "Client mods", clientModsScroll);
        row =
                addRow(
                        form,
                        row,
                        null,
                        dimLabel(
                                "<html><i>One Storm mod per line as Workshop id, then mod id, e.g."
                                        + " 3849289731 vulkan-renderer-b42. Only the mod's java"
                                        + " loads.</i></html>"));

        StormButton ok = StormButton.primary("Save Settings");
        ok.addActionListener(
                e -> {
                    List<String> modLines = new ArrayList<>();
                    for (String line : clientMods.getText().split("\\R")) {
                        if (line.isBlank()) {
                            continue;
                        }
                        ClientMods.Entry entry = ClientMods.parse(line);
                        if (entry == null) {
                            JOptionPane.showMessageDialog(
                                    this,
                                    "\""
                                            + line.trim()
                                            + "\" is not a client mod. Write the Workshop id,"
                                            + " a space, then the mod id.",
                                    "Client mods",
                                    JOptionPane.ERROR_MESSAGE);
                            return;
                        }
                        modLines.add(entry.line());
                    }
                    config.clientMods = modLines;
                    config.gameDir = gameDir.getText().trim();
                    config.jvmPath = jvmPath.getText().trim();
                    config.bootstrapDir = bootstrapDir.getText().trim();
                    config.clientPerfFixes = clientPerfFixes.isSelected();
                    config.lazyTileLoading = lazyTileLoading.isSelected();
                    config.vulkanRenderer =
                            vulkanRenderer.isEnabled()
                                    ? vulkanRenderer.isSelected()
                                    : config.vulkanRenderer && !vulkanProbed;
                    config.skipMenus = skipMenus.isSelected();
                    config.autoMemory = autoMemory.isSelected();
                    config.memoryGb = ((Number) memoryGb.getValue()).intValue();
                    config.globalVmArgs = ServerDialog.splitArgs(globalVmArgs.getText());
                    config.globalGameArgs = ServerDialog.splitArgs(globalGameArgs.getText());
                    accepted = true;
                    dispose();
                });
        StormButton cancel = StormButton.ghost("Cancel");
        cancel.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(ok);
        addRow(form, row, null, buttons);

        getRootPane().setDefaultButton(ok);
        setContentPane(form);
        pack();
        setLocationRelativeTo(owner);
        VulkanProbe.detect(config)
                .thenAccept(result -> SwingUtilities.invokeLater(() -> showVulkanProbe(result)));
    }

    /** A card that cannot run the renderer unticks and locks the box. */
    private void showVulkanProbe(VulkanProbe.Result result) {
        vulkanProbed = true;
        boolean allowed = result.allowsRenderer();
        vulkanRenderer.setEnabled(allowed);
        if (!allowed) {
            vulkanRenderer.setSelected(false);
        }
        vulkanHint.setText(VulkanProbe.describe(result));
        vulkanHint.setForeground(allowed ? StormTheme.TEXT_FAINT : StormTheme.DANGER);
        pack();
    }

    private JPanel withBrowse(JTextField field, boolean directories) {
        JPanel panel = new JPanel(new java.awt.BorderLayout(6, 0));
        panel.setOpaque(false);
        panel.add(field, java.awt.BorderLayout.CENTER);
        StormButton browse = StormButton.secondary("Browse…");
        browse.addActionListener(
                e -> {
                    JFileChooser chooser =
                            new JFileChooser(field.getText().isEmpty() ? null : field.getText());
                    chooser.setFileSelectionMode(
                            directories ? JFileChooser.DIRECTORIES_ONLY : JFileChooser.FILES_ONLY);
                    if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                        field.setText(chooser.getSelectedFile().getAbsolutePath());
                    }
                });
        panel.add(browse, java.awt.BorderLayout.EAST);
        return panel;
    }

    private static int addRow(JPanel form, int row, String label, JComponent field) {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(4, 4, 4, 4);
        gbc.gridy = row;
        gbc.anchor = GridBagConstraints.NORTHWEST;
        if (label != null) {
            gbc.gridx = 0;
            form.add(new JLabel(label + ":"), gbc);
            gbc.gridx = 1;
        } else {
            gbc.gridx = 0;
            gbc.gridwidth = 2;
        }
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1;
        form.add(field, gbc);
        return row + 1;
    }

    private static String memoryHint(int autoGb) {
        long totalBytes = GameMemory.totalSystemBytes();
        if (totalBytes <= 0) {
            return "RAM detection failed — Automatic keeps the game's own -Xmx";
        }
        long totalGb = Math.round((double) totalBytes / (1L << 30));
        if (autoGb <= 0) {
            return "auto: keeps the game's own -Xmx — raising the heap on "
                    + totalGb
                    + " GB RAM would starve the game's native side; manual range "
                    + GameMemory.MANUAL_MIN_GB
                    + "–"
                    + GameMemory.MANUAL_MAX_GB
                    + " GB";
        }
        return "auto: "
                + autoGb
                + " GB of "
                + totalGb
                + " GB RAM (the rest stays free for textures, audio and the OS); manual range "
                + GameMemory.MANUAL_MIN_GB
                + "–"
                + GameMemory.MANUAL_MAX_GB
                + " GB";
    }

    private static int addHint(JPanel form, int row, Path detected, String what) {
        String text =
                detected != null
                        ? "auto: " + detected
                        : "auto-detect failed — set the " + what + " path";
        return addHintText(form, row, text, detected != null);
    }

    private static JLabel dimLabel(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(StormTheme.TEXT_DIM);
        return label;
    }

    private static int addHintText(JPanel form, int row, String text, boolean ok) {
        return addHintLabel(form, row, new JLabel(text), ok);
    }

    private static int addHintLabel(JPanel form, int row, JLabel hint, boolean ok) {
        hint.setFont(hint.getFont().deriveFont(hint.getFont().getSize2D() - 1f));
        hint.setForeground(ok ? StormTheme.TEXT_FAINT : StormTheme.DANGER);
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(0, 4, 4, 4);
        gbc.gridx = 1;
        gbc.gridy = row;
        gbc.anchor = GridBagConstraints.WEST;
        form.add(hint, gbc);
        return row + 1;
    }

    /** Shows the dialog; returns true and mutates {@code config} on OK. */
    public static boolean edit(Window owner, LauncherConfig config) {
        SettingsDialog dialog = new SettingsDialog(owner, config);
        dialog.setVisible(true);
        return dialog.accepted;
    }
}
