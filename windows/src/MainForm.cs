using System;
using System.Drawing;
using System.Windows.Forms;

namespace LanCastSender
{
    public sealed class MainForm : Form
    {
        private readonly TextBox hostBox;
        private readonly NumericUpDown portBox;
        private readonly CheckBox audioBox;
        private readonly NumericUpDown delayBox;
        private readonly Button startButton;
        private readonly Button stopButton;
        private readonly Label statusLabel;
        private readonly TextBox logBox;
        private SenderEngine engine;

        public MainForm()
        {
            Text = "LanCast Beam2 — Windows 發送端";
            ClientSize = new Size(580, 500);
            MinimumSize = new Size(580, 500);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(244, 246, 251);
            Font = new Font("Segoe UI", 9F);

            Panel header = new Panel();
            header.Bounds = new Rectangle(0, 0, 580, 104);
            header.BackColor = Color.FromArgb(29, 78, 216);
            Controls.Add(header);

            Label title = new Label();
            title.Text = "LanCast Beam2";
            title.Font = new Font("Segoe UI", 20F, FontStyle.Bold);
            title.ForeColor = Color.White;
            title.AutoSize = true;
            title.Location = new Point(24, 18);
            header.Controls.Add(title);

            Label subtitle = new Label();
            subtitle.Text = "Windows 螢幕 + 系統音訊 → Samsung Galaxy Beam 2";
            subtitle.Font = new Font("Segoe UI", 9F);
            subtitle.ForeColor = Color.FromArgb(219, 234, 254);
            subtitle.AutoSize = true;
            subtitle.Location = new Point(26, 62);
            header.Controls.Add(subtitle);

            Label ipLabel = new Label();
            ipLabel.Text = "接收端 IP（Beam 2 畫面顯示的位址）";
            ipLabel.ForeColor = Color.FromArgb(51, 65, 85);
            ipLabel.AutoSize = true;
            ipLabel.Location = new Point(24, 124);
            Controls.Add(ipLabel);

            hostBox = new TextBox();
            hostBox.Bounds = new Rectangle(24, 148, 360, 30);
            hostBox.Font = new Font("Segoe UI", 11F);
            hostBox.Text = "192.168.1.23";
            Controls.Add(hostBox);

            Label portLabel = new Label();
            portLabel.Text = "連接埠";
            portLabel.ForeColor = Color.FromArgb(51, 65, 85);
            portLabel.AutoSize = true;
            portLabel.Location = new Point(404, 124);
            Controls.Add(portLabel);

            portBox = new NumericUpDown();
            portBox.Bounds = new Rectangle(404, 148, 130, 30);
            portBox.Minimum = 1;
            portBox.Maximum = 65535;
            portBox.Value = 47821;
            portBox.Font = new Font("Segoe UI", 11F);
            Controls.Add(portBox);

            audioBox = new CheckBox();
            audioBox.Text = "轉發 Windows 系統音訊";
            audioBox.ForeColor = Color.FromArgb(51, 65, 85);
            audioBox.AutoSize = true;
            audioBox.Checked = true;
            audioBox.Location = new Point(24, 199);
            Controls.Add(audioBox);

            Label delayLabel = new Label();
            delayLabel.Text = "音訊延遲";
            delayLabel.ForeColor = Color.FromArgb(51, 65, 85);
            delayLabel.AutoSize = true;
            delayLabel.Location = new Point(278, 200);
            Controls.Add(delayLabel);

            delayBox = new NumericUpDown();
            delayBox.Bounds = new Rectangle(370, 196, 110, 30);
            delayBox.Minimum = 0;
            delayBox.Maximum = 1500;
            delayBox.Increment = 50;
            delayBox.Value = 500;
            delayBox.Font = new Font("Segoe UI", 9F);
            Controls.Add(delayBox);

            Label msLabel = new Label();
            msLabel.Text = "ms";
            msLabel.ForeColor = Color.FromArgb(100, 116, 139);
            msLabel.AutoSize = true;
            msLabel.Location = new Point(486, 200);
            Controls.Add(msLabel);

            startButton = new Button();
            startButton.Text = "開始投屏";
            startButton.Bounds = new Rectangle(24, 232, 250, 46);
            startButton.BackColor = Color.FromArgb(37, 99, 235);
            startButton.ForeColor = Color.White;
            startButton.FlatStyle = FlatStyle.Flat;
            startButton.FlatAppearance.BorderSize = 0;
            startButton.Font = new Font("Segoe UI", 10F, FontStyle.Bold);
            startButton.Click += StartClicked;
            Controls.Add(startButton);

            stopButton = new Button();
            stopButton.Text = "停止";
            stopButton.Bounds = new Rectangle(286, 232, 120, 46);
            stopButton.BackColor = Color.FromArgb(254, 226, 226);
            stopButton.ForeColor = Color.FromArgb(185, 28, 28);
            stopButton.FlatStyle = FlatStyle.Flat;
            stopButton.FlatAppearance.BorderColor = Color.FromArgb(252, 165, 165);
            stopButton.Enabled = false;
            stopButton.Click += StopClicked;
            Controls.Add(stopButton);

            statusLabel = new Label();
            statusLabel.Text = "待機。請先讓 Beam 2 停留在 LanCast 接收頁面。";
            statusLabel.ForeColor = Color.FromArgb(71, 85, 105);
            statusLabel.Bounds = new Rectangle(24, 294, 532, 38);
            Controls.Add(statusLabel);

            logBox = new TextBox();
            logBox.Bounds = new Rectangle(24, 336, 532, 132);
            logBox.Multiline = true;
            logBox.ReadOnly = true;
            logBox.ScrollBars = ScrollBars.Vertical;
            logBox.BackColor = Color.White;
            logBox.ForeColor = Color.FromArgb(71, 85, 105);
            logBox.Font = new Font("Consolas", 8.5F);
            Controls.Add(logBox);

            Label footer = new Label();
            footer.Text = "Windows 10/11 · 音訊延遲預設 500ms · ffmpeg.exe / NAudio.dll 需同資料夾";
            footer.ForeColor = Color.FromArgb(148, 163, 184);
            footer.AutoSize = true;
            footer.Location = new Point(24, 474);
            Controls.Add(footer);
        }

        private void StartClicked(object sender, EventArgs e)
        {
            string host = hostBox.Text.Trim();
            if (host.Length == 0)
            {
                MessageBox.Show(this, "請先輸入 Beam 2 的接收端 IP。", "LanCast",
                    MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }
            if (engine != null)
            {
                engine.Stop();
                engine = null;
            }
            logBox.Clear();
            engine = new SenderEngine();
            engine.OnLog += EngineLog;
            engine.OnState += EngineState;
            startButton.Enabled = false;
            stopButton.Enabled = true;
            hostBox.Enabled = false;
            portBox.Enabled = false;
            audioBox.Enabled = false;
            delayBox.Enabled = false;
            statusLabel.Text = "正在連線到 " + host + ":" + portBox.Value + "…";
            engine.Start(host, (int)portBox.Value, audioBox.Checked, (int)delayBox.Value);
        }

        private void StopClicked(object sender, EventArgs e)
        {
            if (engine != null)
            {
                statusLabel.Text = "正在停止…";
                engine.Stop();
            }
        }

        private void EngineState(string state)
        {
            if (InvokeRequired)
            {
                BeginInvoke(new Action<string>(EngineState), state);
                return;
            }
            if (state == "streaming")
            {
                statusLabel.Text = "正在投屏。可以最小化此視窗；聲音由 Beam 2 播放。";
                statusLabel.ForeColor = Color.FromArgb(21, 128, 61);
            }
            else if (state == "error")
            {
                statusLabel.Text = "連線或編碼失敗，請查看下方日誌。";
                statusLabel.ForeColor = Color.FromArgb(185, 28, 28);
                ResetControls();
            }
            else if (state == "stopped")
            {
                statusLabel.Text = "已停止。";
                statusLabel.ForeColor = Color.FromArgb(71, 85, 105);
                ResetControls();
            }
            else if (state == "connecting")
            {
                statusLabel.Text = "正在連線…";
                statusLabel.ForeColor = Color.FromArgb(37, 99, 235);
            }
        }

        private void ResetControls()
        {
            startButton.Enabled = true;
            stopButton.Enabled = false;
            hostBox.Enabled = true;
            portBox.Enabled = true;
            audioBox.Enabled = true;
            delayBox.Enabled = true;
        }

        private void EngineLog(string message)
        {
            if (InvokeRequired)
            {
                BeginInvoke(new Action<string>(EngineLog), message);
                return;
            }
            string line = DateTime.Now.ToString("HH:mm:ss") + "  " + message + "\r\n";
            logBox.AppendText(line);
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if (engine != null)
            {
                engine.Stop();
                engine = null;
            }
            base.OnFormClosing(e);
        }
    }
}
