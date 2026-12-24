using System;
using System.IO;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Windows.Forms;
class PhysicalStopFixture {
 [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
 [StructLayout(LayoutKind.Sequential)] struct LastInput { public uint Size, Tick; }
 [DllImport("user32.dll")] static extern bool GetLastInputInfo(ref LastInput value);
 [DllImport("user32.dll")] static extern bool GetCursorPos(out Pt value);
 // Read-only metadata: no key codes, text, window titles, hooks, or input emission.
 static string InputState() {
  var info=new LastInput{Size=8};Pt point;bool ok=GetLastInputInfo(ref info);GetCursorPos(out point);
  return ok+","+info.Tick+","+point.X+","+point.Y+","+GetForegroundWindow().ToInt64();
 }
 [StructLayout(LayoutKind.Sequential)] struct Pt {public int X,Y;}
 [StructLayout(LayoutKind.Sequential)] struct Rect {public int L,T,R,B;}
 [DllImport("user32.dll")] static extern IntPtr SetThreadDpiAwarenessContext(IntPtr value);
 [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr hwnd,out Rect value);
 [DllImport("user32.dll")] static extern IntPtr WindowFromPoint(Pt point);
 [DllImport("user32.dll")] static extern IntPtr GetAncestor(IntPtr hwnd,uint flags);
 static void RecordHitTest(string state,Form form,TextBox input){
  IntPtr old=SetThreadDpiAwarenessContext(new IntPtr(-4));Rect b;GetWindowRect(input.Handle,out b);
  Pt point=new Pt{X=(b.L+b.R)/2,Y=(b.T+b.B)/2};IntPtr physical=GetAncestor(WindowFromPoint(point),2);
  SetThreadDpiAwarenessContext(old);IntPtr original=GetAncestor(WindowFromPoint(point),2);
  uint hitPid;GetWindowThreadProcessId(physical,out hitPid);Rect frame;GetWindowRect(form.Handle,out frame);
  File.WriteAllText(Path.Combine(state,"hit-diagnostic.txt"),"hitPid="+hitPid+"|hitProcess="+(hitPid==0?"none":Process.GetProcessById((int)hitPid).ProcessName)+"|frame="+frame.L+","+frame.T+","+frame.R+","+frame.B+"|"+"x="+point.X+"|y="+point.Y+"|physical="+physical.ToInt64()+"|original="+original.ToInt64()+"|self="+form.Handle.ToInt64());
 }
 [DllImport("kernel32.dll")] static extern uint GetCurrentThreadId();
 [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr hwnd, out uint pid);
 [DllImport("user32.dll")] static extern bool AttachThreadInput(uint from, uint to, bool attach);
 [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr hwnd);
 // Harness only: focus exclusively this process-owned fixture, never emit keys into another app.
 static void FocusOwned(Form form, TextBox input) {
  uint ignored;uint foreground=GetWindowThreadProcessId(GetForegroundWindow(),out ignored);uint current=GetCurrentThreadId();
  bool attached=false;
  try { if(foreground!=0 && foreground!=current)attached=AttachThreadInput(current,foreground,true);form.Activate();SetForegroundWindow(form.Handle);input.Focus(); }
  finally {if(attached)AttachThreadInput(current,foreground,false);}
 }
 [STAThread] static void Main(string[] args) {
  string state=args[0]; Directory.CreateDirectory(state);
  Application.ThreadException+=(s,e)=>File.WriteAllText(Path.Combine(state,"fixture-exception.txt"),e.Exception.ToString());
  AppDomain.CurrentDomain.UnhandledException+=(s,e)=>File.WriteAllText(Path.Combine(state,"fixture-unhandled.txt"),e.ExceptionObject.ToString());
  var form=new Form{Text="NEXA Stop Acceptance Fixture",Width=640,Height=220,TopMost=true,StartPosition=FormStartPosition.CenterScreen};
  var input=new TextBox{AccessibleName="Input Field",Name="inputField",Left=20,Top=35,Width=570};
  form.Controls.Add(input);File.WriteAllText(Path.Combine(state,"text.txt"),"");
  input.KeyDown+=(s,e)=>{if(e.KeyCode==Keys.Enter)File.WriteAllText(Path.Combine(state,"enter.txt"),DateTime.UtcNow.ToString("O"));};
  input.TextChanged+=(s,e)=>{File.WriteAllText(Path.Combine(state,"text.txt"),input.Text);File.AppendAllText(Path.Combine(state,"input-timeline.csv"),DateTime.UtcNow.Ticks+","+Stopwatch.GetTimestamp()+","+input.Text.Length+Environment.NewLine);};
  form.FormClosed+=(s,e)=>File.WriteAllText(Path.Combine(state,"closed.txt"),DateTime.UtcNow.ToString("O")+"|"+e.CloseReason);
  string previousInput="";
  long focusStarted=0;bool focusAcked=false;long lastHeartbeat=0;string last="";var watch=Stopwatch.StartNew();var timer=new Timer{Interval=20};
  timer.Tick+=(s,e)=>{
   string inputState=InputState();
   if(inputState!=previousInput){previousInput=inputState;File.AppendAllText(Path.Combine(state,"system-input-metadata.csv"),DateTime.UtcNow.ToString("O")+","+inputState+Environment.NewLine);}
   if(watch.ElapsedMilliseconds-lastHeartbeat>200){lastHeartbeat=watch.ElapsedMilliseconds;File.WriteAllText(Path.Combine(state,"heartbeat.txt"),DateTime.UtcNow.ToString("O")+"|"+form.Handle.ToInt64()+"|"+form.Visible);}
   if(watch.ElapsedMilliseconds>90000||File.Exists(Path.Combine(state,"close.request"))){form.Close();return;}
   string p=Path.Combine(state,"focus.request");if(!File.Exists(p))return;
   string request;try{request=File.ReadAllText(p);}catch(IOException){return;}
   if(request!=last){last=request;focusStarted=watch.ElapsedMilliseconds;focusAcked=false;FocusOwned(form,input);return;}
   if(focusAcked)return;
   bool focused=GetForegroundWindow()==form.Handle&&input.Focused;
   if(!focused && watch.ElapsedMilliseconds-focusStarted<2000)return;
   focusAcked=true;if(focused)RecordHitTest(state,form,input);
   File.WriteAllText(Path.Combine(state,"focus.ack"),request+"|"+focused+"|"+Process.GetCurrentProcess().Id+"|"+form.Handle.ToInt64());
  };
  form.Shown+=(s,e)=>File.WriteAllText(Path.Combine(state,"ready.txt"),Process.GetCurrentProcess().Id.ToString());
  timer.Start();Application.Run(form);
 }
}
