// The window that Stop is measured in. Its position is set before it is created, so it never shows anywhere else.
using System; using System.Drawing; using System.Windows.Forms;
static class StopProbe {
  [System.Runtime.InteropServices.DllImport("user32.dll")]
  static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
  [STAThread] static int Main(string[] a) {
    if (a.Length != 6 || SetThreadDpiAwarenessContext(new IntPtr(-4)) == IntPtr.Zero) return 3;
    var at = new Rectangle(int.Parse(a[0]), int.Parse(a[1]), 1000, 520);
    var expected = new Rectangle(int.Parse(a[2]), int.Parse(a[3]), int.Parse(a[4]), int.Parse(a[5]));
    // Only the panel identified via QueryDisplayConfig by the parent, even when primary.
    var screens = Screen.AllScreens;
    if (screens.Length != 1 || screens[0].Bounds != expected || !expected.Contains(at)) return 3;
    var box = new TextBox { Multiline = true, Dock = DockStyle.Fill, AccessibleName = "Stop probe box", Font = new Font("Segoe UI", 11) };
    var f = new Form { Text = "Stop probe n=0 at=0", StartPosition = FormStartPosition.Manual, Bounds = at };
    // The window itself says when the last character arrived, so a Stop is graded without trusting NEXA's own receipt.
    box.TextChanged += delegate { f.Text = "Stop probe n=" + box.TextLength + " at=" + (long)(DateTime.UtcNow - new DateTime(1970, 1, 1)).TotalMilliseconds; };
    f.Controls.Add(box); Application.Run(f); return 0;
  }
}
