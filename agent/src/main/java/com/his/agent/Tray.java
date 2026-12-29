package com.his.agent;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.logging.Logger;

/** 托盘图标：显示运行状态，可打开配置目录、退出。无图形界面的环境跳过。 */
final class Tray {
    private static final Logger LOG = Logger.getLogger(Tray.class.getName());

    private Tray() {}

    static void install(AgentConfig config, Runnable onExit) {
        if (GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) return;
        try {
            PopupMenu menu = new PopupMenu();
            MenuItem title = new MenuItem("HIS Agent " + AgentMain.version() + " (127.0.0.1:" + config.port + ")");
            title.setEnabled(false);
            MenuItem open = new MenuItem("Open folder / 打开配置目录");
            open.addActionListener(e -> {
                try { Desktop.getDesktop().open(AgentPaths.home().toFile()); } catch (Exception ex) { LOG.warning("Cannot open folder: " + ex); }
            });
            MenuItem exit = new MenuItem("Exit / 退出");
            exit.addActionListener(e -> { onExit.run(); System.exit(0); });
            menu.add(title);
            menu.addSeparator();
            menu.add(open);
            menu.add(exit);
            TrayIcon icon = new TrayIcon(icon(), "HIS 本地助手", menu);
            icon.setImageAutoSize(true);
            SystemTray.getSystemTray().add(icon);
        } catch (AWTException | RuntimeException e) {
            LOG.warning("Tray icon unavailable: " + e);
        }
    }

    private static Image icon() {
        BufferedImage img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0x1F6FEB));
        g.fillRoundRect(0, 0, 32, 32, 8, 8);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22));
        g.drawString("H", 8, 24);
        g.dispose();
        return img;
    }
}
