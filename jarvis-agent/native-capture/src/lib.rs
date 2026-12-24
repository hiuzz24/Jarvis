//! Scoped read-only DXGI backend. No input, filesystem, network or full-desktop CPU readback.
use std::{cell::RefCell, collections::HashMap, sync::atomic::{AtomicU64,Ordering}};
use windows::{core::Interface, Win32::{Foundation::*, Graphics::{Direct3D::*, Direct3D11::*, Dxgi::*, Dxgi::Common::*}, System::Threading::*, UI::{WindowsAndMessaging::*,HiDpi::*}}};

const MAX_PIXELS:u64=4_194_304;
const LOST:i32=-2;
#[derive(Clone,Copy,Debug,PartialEq)]
struct Region { left:i32, top:i32, width:u32, height:u32 }
fn crop(region:Region, output:RECT)->Option<D3D11_BOX> {
    let right=i64::from(region.left)+i64::from(region.width);
    let bottom=i64::from(region.top)+i64::from(region.height);
    if region.width==0 || region.height==0 || u64::from(region.width)*u64::from(region.height)>MAX_PIXELS
        || region.left<output.left || region.top<output.top || right>i64::from(output.right) || bottom>i64::from(output.bottom) { return None; }
    Some(D3D11_BOX {left:(i64::from(region.left)-i64::from(output.left)) as u32,top:(i64::from(region.top)-i64::from(output.top)) as u32,
        right:(right-i64::from(output.left)) as u32,bottom:(bottom-i64::from(output.top)) as u32,front:0,back:1})
}
struct Capture {
    hwnd:HWND,pid:u32,started_ms:u64,dpi:u32,region:Region,
    _device:ID3D11Device,context:ID3D11DeviceContext,duplication:IDXGIOutputDuplication,
    staging:ID3D11Texture2D,source_box:D3D11_BOX,
}
thread_local! { static SESSIONS:RefCell<HashMap<u64,Capture>>=RefCell::new(HashMap::new()); }
static IDS:AtomicU64=AtomicU64::new(1);
struct DpiGuard(DPI_AWARENESS_CONTEXT);
impl DpiGuard {
    unsafe fn enter()->Option<Self>{let old=SetThreadDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);if old.0.is_null(){None}else{Some(Self(old))}}
}
impl Drop for DpiGuard {fn drop(&mut self){unsafe{let _=SetThreadDpiAwarenessContext(self.0);}}}
unsafe fn window_identity(hwnd:HWND)->Option<(u32,u64,Region,u32)> {
    if !IsWindowVisible(hwnd).as_bool() || IsIconic(hwnd).as_bool() {return None;}
    let mut pid=0;GetWindowThreadProcessId(hwnd,Some(&mut pid));
    let process=OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION,false,pid).ok()?;
    let(mut created,mut exited,mut kernel,mut user)=(FILETIME::default(),FILETIME::default(),FILETIME::default(),FILETIME::default());
    let times=GetProcessTimes(process,&mut created,&mut exited,&mut kernel,&mut user);let _=CloseHandle(process);
    if times.is_err(){return None;}
    let ticks=(u64::from(created.dwHighDateTime)<<32)|u64::from(created.dwLowDateTime);
    let started_ms=ticks.checked_sub(116_444_736_000_000_000)?/10_000;
    let mut rect=RECT::default();let mut origin=POINT::default();
    GetClientRect(hwnd,&mut rect).ok()?;
    if !windows::Win32::Graphics::Gdi::ClientToScreen(hwnd,&mut origin).as_bool(){return None;}
    if rect.right<=0 || rect.bottom<=0 {return None;}
    let region=Region{left:origin.x,top:origin.y,width:rect.right as u32,height:rect.bottom as u32};
    // Any visible overlapping higher-z window makes desktop pixels unsafe to attribute to this target.
    let mut above=GetWindow(hwnd,GW_HWNDPREV).ok();let mut count=0;
    while let Some(w)=above {
        count+=1;if count>512{return None;}
        if IsWindowVisible(w).as_bool() && !IsIconic(w).as_bool() {
            let mut other=RECT::default();GetWindowRect(w,&mut other).ok()?;
            if i64::from(other.left)<i64::from(region.left)+i64::from(region.width) && i64::from(other.right)>i64::from(region.left)
                && i64::from(other.top)<i64::from(region.top)+i64::from(region.height) && i64::from(other.bottom)>i64::from(region.top) {return None;}
        }
        above=GetWindow(w,GW_HWNDPREV).ok();
    }
    let dpi=GetDpiForWindow(hwnd);if dpi==0{return None;}
    Some((pid,started_ms,region,dpi))
}
impl Capture {
    unsafe fn open(hwnd:HWND,pid:u32,started_ms:u64,region:Region,dpi:u32)->Option<Self> {
        if window_identity(hwnd)?!=(pid,started_ms,region,dpi){return None;}
        let factory:IDXGIFactory1=CreateDXGIFactory1().ok()?;
        let mut ai=0;
        while let Ok(adapter)=factory.EnumAdapters1(ai) {
            ai+=1;let mut oi=0;
            while let Ok(output)=adapter.EnumOutputs(oi) {
                oi+=1;let desc=output.GetDesc().ok()?;
                if !desc.AttachedToDesktop.as_bool() || desc.Rotation!=DXGI_MODE_ROTATION_IDENTITY{continue;}
                let Some(source_box)=crop(region,desc.DesktopCoordinates) else {continue;};
                let(mut device,mut context)=(None,None);
                let adapter_base:IDXGIAdapter=adapter.cast().ok()?;
                D3D11CreateDevice(&adapter_base,D3D_DRIVER_TYPE_UNKNOWN,HMODULE::default(),D3D11_CREATE_DEVICE_BGRA_SUPPORT,
                    None,D3D11_SDK_VERSION,Some(&mut device),None,Some(&mut context)).ok()?;
                let device=device?;let context=context?;
                let output1:IDXGIOutput1=output.cast().ok()?;
                let duplication=output1.DuplicateOutput(&device).ok()?;
                let td=D3D11_TEXTURE2D_DESC{Width:region.width,Height:region.height,MipLevels:1,ArraySize:1,
                    Format:DXGI_FORMAT_B8G8R8A8_UNORM,SampleDesc:DXGI_SAMPLE_DESC{Count:1,Quality:0},
                    Usage:D3D11_USAGE_STAGING,BindFlags:0,CPUAccessFlags:D3D11_CPU_ACCESS_READ.0 as u32,MiscFlags:0};
                let mut staging=None;device.CreateTexture2D(&td,None,Some(&mut staging)).ok()?;
                return Some(Self{hwnd,pid,started_ms,dpi,region,_device:device,context,duplication,staging:staging?,source_box});
            }
        }
        None
    }
    unsafe fn next(&mut self,destination:*mut u8,length:usize)->i32 {
        let required=self.region.width as usize*self.region.height as usize*4;
        if destination.is_null() || length!=required{return -1;}
        if window_identity(self.hwnd)!=Some((self.pid,self.started_ms,self.region,self.dpi)){return LOST;}
        let mut info=DXGI_OUTDUPL_FRAME_INFO::default();let mut resource=None;
        if let Err(error)=self.duplication.AcquireNextFrame(40,&mut info,&mut resource) {
            return if error.code()==DXGI_ERROR_WAIT_TIMEOUT {0}else{LOST};
        }
        let copied=(||->Option<()> {
            let texture:ID3D11Texture2D=resource?.cast().ok()?;
            self.context.CopySubresourceRegion(&self.staging,0,0,0,0,&texture,0,Some(&self.source_box));
            let mut mapped=D3D11_MAPPED_SUBRESOURCE::default();
            self.context.Map(&self.staging,0,D3D11_MAP_READ,0,Some(&mut mapped)).ok()?;
            let valid=window_identity(self.hwnd)==Some((self.pid,self.started_ms,self.region,self.dpi))
                && !mapped.pData.is_null() && mapped.RowPitch>=self.region.width*4;
            if valid {
                for row in 0..self.region.height as usize {
                    std::ptr::copy_nonoverlapping((mapped.pData as *const u8).add(row*mapped.RowPitch as usize),
                        destination.add(row*self.region.width as usize*4),self.region.width as usize*4);
                }
            }
            self.context.Unmap(&self.staging,0);
            if valid {Some(())}else{None}
        })();
        let released=self.duplication.ReleaseFrame().is_ok();
        if copied.is_some() && released{1}else{std::ptr::write_bytes(destination,0,required);LOST}
    }
}
#[no_mangle]
pub unsafe extern "C" fn nexa_dxgi_open(hwnd:u64,pid:u32,started_ms:u64,left:i32,top:i32,width:u32,height:u32,dpi:u32)->u64 {
    if std::env::consts::OS!="windows" || u64::from(width)*u64::from(height)>MAX_PIXELS{return 0;}
    let Some(_dpi)=DpiGuard::enter()else{return 0;};
    let region=Region{left,top,width,height};
    let Some(capture)=Capture::open(HWND(hwnd as usize as *mut _),pid,started_ms,region,dpi)else{return 0;};
    let id=IDS.fetch_add(1,Ordering::Relaxed);SESSIONS.with(|s|{s.borrow_mut().insert(id,capture);});id
}
#[no_mangle]
pub unsafe extern "C" fn nexa_dxgi_next(id:u64,destination:*mut u8,length:u64)->i32 {
    let Some(_dpi)=DpiGuard::enter()else{return -1;};
    SESSIONS.with(|s|s.borrow_mut().get_mut(&id).map(|c|c.next(destination,length as usize)).unwrap_or(-1))
}
#[no_mangle]
pub extern "C" fn nexa_dxgi_close(id:u64) {SESSIONS.with(|s|{s.borrow_mut().remove(&id);});}

#[cfg(test)] mod tests {
    use super::*;
    #[test] fn crop_handles_negative_monitor_origin_and_rejects_spanning_rotation_scope() {
        let output=RECT{left:-1920,top:0,right:0,bottom:1080};
        let b=crop(Region{left:-1800,top:10,width:800,height:600},output).unwrap();
        assert_eq!((b.left,b.top,b.right,b.bottom),(120,10,920,610));
        assert!(crop(Region{left:-100,top:10,width:800,height:600},output).is_none());
        assert!(crop(Region{left:-1800,top:10,width:0,height:600},output).is_none());
        assert!(crop(Region{left:i32::MAX,top:10,width:u32::MAX,height:600},output).is_none());
    }
    #[test] fn unknown_handle_does_not_capture_or_close_another_session() {
        let mut out=[0u8;4];assert_eq!(unsafe{nexa_dxgi_next(u64::MAX,out.as_mut_ptr(),4)},-1);
        nexa_dxgi_close(u64::MAX);assert_eq!(out,[0u8;4]);
    }
}
