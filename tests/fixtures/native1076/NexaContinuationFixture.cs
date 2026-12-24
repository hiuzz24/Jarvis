using System;
using System.IO;
using System.Text;
using System.Windows.Forms;

class NexaContinuationFixture {
    [STAThread]
    static void Main(string[] args) {
        string title = "NEXA Continuation Fixture";
        string stateDir = @"D:\jarvis\.local\nexa-phase11-continuation-20261217\fixture\state";
        int ttlMs = 300000;
        bool staticMode = false;
        for (int i = 0; i < args.Length; i++) {
            if ("--static".Equals(args[i])) staticMode=true;
            else if ("--title".Equals(args[i]) && i + 1 < args.Length) title = args[++i];
            else if ("--state-dir".Equals(args[i]) && i + 1 < args.Length) stateDir = args[++i];
            else if ("--ttl-ms".Equals(args[i]) && i + 1 < args.Length) int.TryParse(args[++i], out ttlMs);
        }
        Directory.CreateDirectory(stateDir);
        File.WriteAllText(Path.Combine(stateDir, "count.txt"), "0");
        File.WriteAllText(Path.Combine(stateDir, "text.txt"), "");
        File.WriteAllText(Path.Combine(stateDir, "checked.txt"), "false");
        File.WriteAllText(Path.Combine(stateDir, "selected.txt"), "");
        File.WriteAllText(Path.Combine(stateDir, "hotkey.txt"), "");

        Application.EnableVisualStyles();
        var form = new Form {
            Text = title,
            Width = 520,
            Height = 420,
            StartPosition = FormStartPosition.Manual,
            Left = 140,
            Top = 120
        };

        int count = 0;
        var btn = new Button {
            Name = "countButton",
            Text = "Count 0",
            AccessibleName = "Count 0",
            Left = 24,
            Top = 20,
            Width = 220,
            Height = 44
        };
        btn.Click += (s, e) => {
            count++;
            string label = "Count " + count;
            btn.Text = label;
            btn.AccessibleName = label;
            File.WriteAllText(Path.Combine(stateDir, "count.txt"), count.ToString());
        };

        var check = new CheckBox {
            Name = "enableModeCheck",
            Text = "Enable Mode",
            AccessibleName = "Enable Mode",
            Left = 264,
            Top = 30,
            Width = 200,
            Height = 28
        };
        check.CheckedChanged += (s, e) => {
            File.WriteAllText(Path.Combine(stateDir, "checked.txt"), check.Checked ? "true" : "false");
        };

        var input = new TextBox {
            Name = "inputField",
            AccessibleName = "Input Field",
            Left = 24,
            Top = 82,
            Width = 440
        };
        input.TextChanged += (s, e) => {
            File.WriteAllText(Path.Combine(stateDir, "text.txt"), input.Text);
        };
        input.KeyDown += (s, e) => {
            if (e.Control && e.KeyCode == Keys.A) {
                input.SelectAll();
                input.AccessibleName = "Input Field [ctrl+a]";
                File.WriteAllText(Path.Combine(stateDir, "hotkey.txt"), "ctrl+a");
            } else if (e.KeyCode == Keys.Enter) {
                input.AccessibleName = "Input Field [enter]";
                File.WriteAllText(Path.Combine(stateDir, "hotkey.txt"), "enter");
                e.SuppressKeyPress = true;
            }
        };

        var list = new ListBox {
            Name = "optionsList",
            AccessibleName = "Options List",
            Left = 24,
            Top = 122,
            Width = 210,
            Height = 110
        };
        list.Items.AddRange(new object[] { "Alpha", "Beta", "Gamma" });
        list.SelectedIndexChanged += (s, e) => {
            string sel = list.SelectedItem == null ? "" : list.SelectedItem.ToString();
            File.WriteAllText(Path.Combine(stateDir, "selected.txt"), sel);
        };

        var sb = new StringBuilder();
        for (int i = 1; i <= 40; i++) sb.AppendLine("Fixture log line " + i);
        var logBox = new TextBox {
            Name = "logBox",
            AccessibleName = "Log Box",
            Multiline = true,
            ScrollBars = ScrollBars.Vertical,
            ReadOnly = false,
            Left = 24,
            Top = 244,
            Width = 440,
            Height = 110,
            Text = sb.ToString()
        };

        form.Controls.Add(btn);
        form.Controls.Add(check);
        form.Controls.Add(input);
        form.Controls.Add(list);
        form.Controls.Add(logBox);

        if (staticMode) {
            form.Controls.Clear();
            form.Controls.Add(new Label { Text="NEXA synthetic static image fixture", Dock=DockStyle.Fill,
                BackColor=System.Drawing.Color.White, ForeColor=System.Drawing.Color.Black, TextAlign=System.Drawing.ContentAlignment.MiddleCenter });
        }
        var timer = new Timer { Interval = Math.Max(5000, ttlMs) };
        timer.Tick += (s, e) => form.Close();
        timer.Start();

        Application.Run(form);
    }
}
