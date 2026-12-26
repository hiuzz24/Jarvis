// The window that Stop is measured in. Its position is set before it is created, so it never shows anywhere else.
using System; using System.Drawing; using System.Windows.Forms;
static class StopProbe {
  [STAThread] static int Main(string[] a) {
    var at = new Rectangle(int.Parse(a[0]), int.Parse(a[1]), 1000, 520);
    // Refuse to show at all unless one screen other than the main one holds the whole window.
    var s = Screen.FromRectangle(at); if (s.Primary || !s.Bounds.Contains(at)) return 3;
    var box = new TextBox { Multiline = true, Dock = DockStyle.Fill, AccessibleName = "Stop probe box", Font = new Font("Segoe UI", 11) };
    var f = new Form { Text = "Stop probe n=0 at=0", StartPosition = FormStartPosition.Manual, Bounds = at };
    // The window itself says when the last character arrived, so a Stop is graded without trusting NEXA's own receipt.
    box.TextChanged += delegate { f.Text = "Stop probe n=" + box.TextLength + " at=" + (long)(DateTime.UtcNow - new DateTime(1970, 1, 1)).TotalMilliseconds; };
    f.Controls.Add(box); Application.Run(f); return 0;
  }
}
