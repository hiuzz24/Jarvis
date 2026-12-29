// Dedicated S1 control. All title fields are counts, booleans or timestamps. Never receive a path.
using System;
using System.Drawing;
using System.Globalization;
using System.Windows.Forms;
using System.Runtime.InteropServices;
using System.Text;

public static class StopProbe {
  [DllImport("user32.dll")] static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
  static readonly DateTime Origin = new DateTime(1970,1,1,0,0,0,DateTimeKind.Utc);
  static long Now() { return (long)(DateTime.UtcNow-Origin).TotalMilliseconds; }

  public static string TestSequence() {
    var b=new StringBuilder(640);
    for(int i=0;i<160;i++) b.Append(i.ToString("000",CultureInfo.InvariantCulture)).Append(" ");
    return b.ToString();
  }

  [STAThread] static int Main(string[] a) {
    if(a.Length!=7 || !(a[6]=="type" || a[6]=="drag") ||
        SetThreadDpiAwarenessContext(new IntPtr(-4))==IntPtr.Zero) return 3;
    var expected=new Rectangle(int.Parse(a[2]),int.Parse(a[3]),int.Parse(a[4]),int.Parse(a[5]));
    var at=new Rectangle(int.Parse(a[0]),int.Parse(a[1]),1000,520);
    var screens=Screen.AllScreens;
    if(screens.Length!=1 || screens[0].Bounds!=expected || !expected.Contains(at)) return 3;
    var f=new Form { StartPosition=FormStartPosition.Manual, Bounds=at, MaximizeBox=false,
                     BackColor=Color.FromArgb(231,235,238), AutoScaleMode=AutoScaleMode.None,
                     FormBorderStyle=FormBorderStyle.FixedSingle };
    string kind=a[6], sequence=TestSequence();
    int n=0, down=0, up=0;
    bool prefix=true, moved=false, dropped=false, held=false, valid=true;
    long first=0, last=0;
    Action report=delegate {
      f.Text=string.Format(CultureInfo.InvariantCulture,"Stop probe {0} {1} {2} {3} {4} {5} {6} {7} {8} {9} {10}",
          kind,n,prefix?1:0,down,up,moved?1:0,dropped?1:0,held?1:0,first,last,valid?1:0);
    };
    Action mark=delegate {
      last=Now(); if(first==0) first=last; report();
    };
    f.Shown+=delegate { if(!expected.Contains(f.Bounds)) f.Close(); };
    if(kind=="type"){
      var box=new TextBox {Multiline=true, Dock=DockStyle.Fill, AccessibleName="Stop probe box",
                            Font=new Font("Segoe UI",11)};
      box.TextChanged+=delegate {
        var current=box.Text;
        prefix=prefix && current.Length>n && sequence.StartsWith(current,StringComparison.Ordinal);
        n=current.Length; mark();
      };
      f.Controls.Add(box);
    } else {
      var start=new Rectangle(72,194,88,88);
      var end=new Rectangle(820,194,88,88);
      var token=start;
      f.Paint+=delegate(object sender,PaintEventArgs e) {
        using(var source=new SolidBrush(Color.FromArgb(216,19,177)))
        using(var dest=new SolidBrush(Color.FromArgb(11,171,139))) {
          e.Graphics.FillRectangle(dest,end);
          e.Graphics.FillRectangle(source,token);
        }
      };
      f.MouseDown+=delegate(object sender, MouseEventArgs e) {
        down++; valid=valid && e.Button==MouseButtons.Left && start.Contains(e.Location) && !held;
        held=true; f.Capture=true; mark();
      };
      f.MouseMove+=delegate(object sender,MouseEventArgs e) {
        if(!held || (e.Button & MouseButtons.Left)==0) return;
        moved=moved || e.X>start.Right;
        token.Location=new Point(e.X-44,e.Y-44);
        f.Invalidate(); mark();
      };
      f.MouseUp+=delegate(object sender, MouseEventArgs e) {
        up++; valid=valid && held && e.Button==MouseButtons.Left;
        held=false; dropped=dropped || end.Contains(e.Location); f.Capture=false; mark();
      };
    }
    report(); Application.Run(f); return 0;
  }
}