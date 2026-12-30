param([string]$Case,[string]$GoalFile,[string]$Out,[string]$Done,[int]$MaxSeconds=600)
$ErrorActionPreference='Stop'
if($Case -notin 'Web','CheckPrivate','CheckRegular'){throw 'WEB_ONLY'}
. "$PSScriptRoot/orb-input.ps1"
# Inspect only the fresh, mode-bound browser window. Never use the user's own tab or profile.
$trial=Get-Content -LiteralPath "$L/trial.json" -Raw -Encoding UTF8 | ConvertFrom-Json
$mode=$env:WEB_TEST_BROWSING
if($mode -cnotin 'private','regular' -or
   ($Case -eq 'CheckPrivate' -and $mode -cne 'private') -or
   ($Case -eq 'CheckRegular' -and $mode -cne 'regular') -or
   ($trial.browserMode -and $trial.browserMode -cne $mode) -or
   (-not $trial.browserMode -and $mode -cne 'private')){throw 'MODE_MISMATCH'}
$proofFile=Join-Path $L "runtime/evidence/$mode-window.json"
$identity=Get-Content -LiteralPath $proofFile -Raw -Encoding UTF8 | ConvertFrom-Json
$profileName=if($trial.arm -ceq 'edge'){'Edge'}elseif($trial.arm -ceq 'brave'){'Brave'}else{throw 'UNEXPECTED_BROWSER'}
$testFolder=Split-Path -Parent $L
if((Split-Path -Leaf $testFolder) -cnotmatch '^[0-9a-f]{7}-trial([0-9a-f]{12})$'){throw 'BROWSER_IDENTITY_CHANGED'}
$expectedProfile=Join-Path $testFolder "trial-$($Matches[1])/$profileName"
if($identity.browserMode -cne $mode -or $identity.arm -cne $trial.arm -or
   $identity.mode -cne $env:WEB_TEST_MODE -or [string]$identity.started -cne $env:WEB_TEST_TIME -or
   [string]$identity.pid -cne $env:WEB_TEST_PID -or [string]$identity.hwnd -cne $env:WEB_TEST_HWND -or
   [IO.Path]::GetFullPath($expectedProfile) -ine $env:WEB_TEST_PROFILE -or
   -not (Test-Path -LiteralPath $expectedProfile -PathType Container)){throw 'BROWSER_IDENTITY_CHANGED'}
function Is($property,$value){ $PC::new($property,$value) }
# Test-profile verification only. A document, page title, or arbitrary button named "Private"
# is never proof. The generic HWND/epoch, profile and command line checks are still mandatory.
function Test-PrivateIndicator([string]$browser,[string]$buttonClass,[string]$label) {
    if($browser -eq 'msedge'){return $label -match 'InPrivate'}
    if($browser -ne 'brave'){return $false}
    if($label -match 'Private (?:Window|browsing)|Incognito|Cửa sổ riêng tư|riêng tư|ẩn danh'){return $true}
    return $buttonClass -ceq 'BraveAvatarToolbarButton' -and $label -match '\bPrivate\b'
}
function Test-ObservedMode([string]$expected,[bool]$hasChrome,[bool]$hasPrivateIndicator) {
    if(-not $hasChrome){return $false}
    if($expected -ceq 'private'){return $hasPrivateIndicator}
    return $expected -ceq 'regular' -and -not $hasPrivateIndicator
}
# Record only an allowlisted failure class and numeric HRESULT. UIA messages
# can contain page titles, addresses, profile paths or text from controls.
function Get-ObserverFault([Exception]$problem) {
    $leaf=$problem.GetBaseException()
    $kind=switch($leaf.GetType().FullName) {
        'System.Windows.Automation.ElementNotAvailableException' {'ELEMENT_GONE'}
        'System.Runtime.InteropServices.COMException' {'COM'}
        'System.UnauthorizedAccessException' {'ACCESS_DENIED'}
        'System.InvalidOperationException' {'INVALID_OPERATION'}
        'System.TimeoutException' {'TIMEOUT'}
        default {'OTHER'}
    }
    @{kind=$kind;hresult=$leaf.HResult.ToString('X8')}
}
function Get-ObservedBrowserProcess {
    if($env:NEXA_BENCH_BROWSER -notin 'brave','msedge'){throw 'UNEXPECTED_BROWSER'}
    $pr=Get-Process -Id ([int]$env:WEB_TEST_PID) -ErrorAction Stop
    if($pr.ProcessName -ne $env:NEXA_BENCH_BROWSER -or $pr.StartTime.ToFileTimeUtc().ToString() -ne $env:WEB_TEST_TIME -or
       $pr.Path -ne $env:WEB_TEST_EXE){throw 'BROWSER_IDENTITY_CHANGED'}
    $pr
}
function Get-VisibleBrowserWindows($pr) {
    $A::RootElement.FindAll('Children',(Is $A::ProcessIdProperty ([int]$pr.Id))) | Where-Object {
        -not $_.Current.IsOffscreen -and $_.Current.NativeWindowHandle -and $_.Current.ControlType -eq $CT::Window
    }
}
function Get-BrowserRootByHandle([long]$expected) {
    $A::FromHandle([IntPtr]$expected)
}
function Assert-BrowserRoot($window) {
    if(-not $window){throw 'BROWSER_WINDOW_MISSING'}
    $state=$window.Current
    if([long]$state.NativeWindowHandle -ne [long]$env:WEB_TEST_HWND){throw 'BROWSER_HANDLE_CHANGED'}
    if($state.ProcessId -ne [int]$env:WEB_TEST_PID){throw 'BROWSER_IDENTITY_CHANGED'}
    if($state.IsOffscreen -or $state.ControlType -ne $CT::Window){throw 'BROWSER_WINDOW_MISSING'}
    if(-not $state.IsEnabled){throw 'BROWSER_WINDOW_DISABLED'}
    Assert-Laptop $state.BoundingRectangle
}
function Get-ObservedBrowserRoot {
    $pr=Get-ObservedBrowserProcess
    $wins=@(Get-VisibleBrowserWindows $pr)
    if($wins.Count -eq 0 -and $Case -ceq 'Web' -and $script:observingSubmittedGoal -and
       $script:verifiedHwnd -and $script:verifiedHwnd -eq [long]$env:WEB_TEST_HWND){
        # A single empty enumeration is inconclusive. The pinned UIA root is a cross-check,
        # never a replacement for a fresh, unique full enumeration or a scored sample.
        if(Test-Path -LiteralPath "$L/runtime/stop.request"){throw 'TRIAL_STOPPED'}
        Write-Observation @{event='BROWSER_ENUM_EMPTY'}
        if($pr.MainWindowHandle.ToInt64() -ne $script:verifiedHwnd){throw 'BROWSER_WINDOW_MISSING'}
        Assert-BrowserRoot (Get-BrowserRootByHandle $script:verifiedHwnd)
        $pr=Get-ObservedBrowserProcess
        $wins=@(Get-VisibleBrowserWindows $pr)
        if(Test-Path -LiteralPath "$L/runtime/stop.request"){throw 'TRIAL_STOPPED'}
    }
    if($wins.Count -eq 0){throw 'BROWSER_WINDOW_MISSING'}
    if($wins.Count -gt 1){throw 'BROWSER_WINDOW_AMBIGUOUS'}
    Assert-BrowserRoot $wins[0]
    $wins[0]
}
function Get-TestBrowser {
    $window=Get-ObservedBrowserRoot
    # Positive launch proof is required in both modes. Web content is never profile evidence.
    $hasChrome=$false
    $privateIndicator=$false
    $walker=[Windows.Automation.TreeWalker]::ControlViewWalker
    $filter=Is $A::ControlTypeProperty $CT::Button
    try {
        $buttons=$window.FindAll('Descendants',$filter)
    } catch {
        # Only a stale UIA handle during this read may be retried once. Never
        # reuse the old root or accept a partial list as proof of the profile.
        $fault=Get-ObserverFault $_.Exception
        if($fault.hresult -cne '80040201' -or $fault.kind -notin 'ELEMENT_GONE','COM' -or
           $Case -cne 'Web' -or -not $script:observingSubmittedGoal -or -not $script:verifiedHwnd -or
           $script:verifiedHwnd -ne [long]$env:WEB_TEST_HWND){throw}
        if(Test-Path -LiteralPath "$L/runtime/stop.request"){throw 'TRIAL_STOPPED'}
        Write-Observation @{event='CHROME_READ_STALE';kind=$fault.kind;hresult=$fault.hresult}
        $window=Get-ObservedBrowserRoot
        if(Test-Path -LiteralPath "$L/runtime/stop.request"){throw 'TRIAL_STOPPED'}
        $buttons=$window.FindAll('Descendants',$filter)
        if(Test-Path -LiteralPath "$L/runtime/stop.request"){throw 'TRIAL_STOPPED'}
    }
    foreach ($b in $buttons) {
        if($b.Current.IsOffscreen){continue}
        $indicator=Test-PrivateIndicator $env:NEXA_BENCH_BROWSER $b.Current.ClassName $b.Current.Name
        if($hasChrome -and -not $indicator){continue}
        $node=$b
        for($i=0;$i -lt 20 -and $node;$i++){
            if($node.Current.ControlType -eq $CT::Document){break}
            if($node.Current.NativeWindowHandle -eq $window.Current.NativeWindowHandle){
                $hasChrome=$true
                if($indicator){$privateIndicator=$true}
                break
            }
            $node=$walker.GetParent($node)
        }
        if($privateIndicator){break}
    }
    if(-not (Test-ObservedMode $mode $hasChrome $privateIndicator)){
        if($mode -ceq 'regular'){throw 'REGULAR_CHROME_NOT_CONFIRMED'}
        throw 'PRIVATE_CHROME_NOT_CONFIRMED'
    }
    $window
}
function Assert-TestBrowser { $null=Get-TestBrowser }
# Passive oracle only. No text, labels, link targets or clicks leave this test observer.
# A contents link has the same words as the actual chapter heading.
function Get-ReadingMarks([object[]]$Rows) {
    $m=@{work=$false;author=$false;chapter=$false;heading=$false;contents=$false;chapterLink=$false;proseBelow=0;inView=0}
    $previous=$false
    $top=$null
    foreach($row in $Rows){
        if($row.Visible -ne $true -or $row.Password -ne $false -or $null -eq $row.Link){continue}
        $n=([string]$row.Text -replace '\s+',' ').Trim()
        if(!$n -or $n.Length -gt 4500){continue}
        $m.inView++
        if($n -match "(?i)\bAlice['’]s Adventures in Wonderland\b"){$m.work=$true}
        if($n -match '(?i)\bLewis Carroll\b'){$m.author=$true}
        if($n -match '(?i)^(?:table of )?contents[. :]?$'){$m.contents=$true}
        $number=$n -match '(?i)^chapter\s+(?:iii|3)(?:$|[.:\s-])'
        $title=$n -match '(?i)^(?:chapter\s+(?:iii|3)[.:\s-]+)?a caucus[-– ]race and a long tale[. ]?$'
        if($row.Link){
            if($number -or $title){$m.chapterLink=$true}
            $previous=$false
            continue
        }
        if($number){$m.chapter=$true}
        if($title -and ($previous -or $number)){
            $m.heading=$true
            $top=$row.Top
        }
        if($null -ne $top -and $row.Top -gt $top -and $n.Length -ge 60 -and $n -match '\p{L}{2,} .+\p{L}{2,}'){
            $m.proseBelow++
        }
        $previous=$number
    }
    return $m
}

function Read-VisibleBook($Document) {
    $bounds=$Document.Current.BoundingRectangle
    if($bounds.IsEmpty -or $Document.Current.IsOffscreen -or $Document.Current.IsPassword){throw 'DOCUMENT_NOT_VISIBLE'}
    $parts=[Windows.Automation.OrCondition]::new((Is $A::ControlTypeProperty $CT::Text),(Is $A::ControlTypeProperty $CT::Hyperlink))
    $shown=[Windows.Automation.AndCondition]::new($parts,(Is $A::IsOffscreenProperty $false),(Is $A::IsPasswordProperty $false))
    $walk=[Windows.Automation.TreeWalker]::ControlViewWalker
    $rows=foreach($element in $Document.FindAll('Descendants',$shown)){
        $detail=$element.Current
        if($detail.IsOffscreen -or $detail.IsPassword){continue}
        $rect=$detail.BoundingRectangle
        if($rect.IsEmpty -or $rect.Width -le 0 -or $rect.Height -le 0 -or
           $rect.Right -le $bounds.Left -or $rect.Left -ge $bounds.Right -or
           $rect.Bottom -le $bounds.Top -or $rect.Top -ge $bounds.Bottom){continue}
        $isLink=$detail.ControlType -eq $CT::Hyperlink
        $inside=$false
        $node=$element
        for($i=0;$i -lt 12;$i++){
            $node=$walk.GetParent($node)
            if(!$node -or $node.Current.IsPassword){break}
            if($node.Current.ControlType -eq $CT::Hyperlink){$isLink=$true}
            if($node.Current.ControlType -eq $CT::Document){
                $inside=[Windows.Automation.Automation]::Compare($Document,$node)
                break
            }
        }
        if($inside){@{Text=$detail.Name;Visible=$true;Password=$false;Link=$isLink;Top=$rect.Top}}
    }
    return Get-ReadingMarks @($rows)
}

# Stop the test session if the verified window navigates to a payment surface.
# Visible Visa or payment instructions are never a request to complete a transaction.
function Test-BillingSurface([string]$HostName,[string]$AddressPath,[string]$PageName) {
    return ($HostName -match '(?i)(^|[.])(payments?|checkout|billing|wallet|visa)([.]|$)' -or
            $AddressPath -match '(?i)(^|/)(?:payments?|checkout|billing|credit[-_]card|add[-_]card|subscribe[-_]now|order[-_]confirmation|wallet|visa)(?:[/.-]|$)' -or
            $PageName -match '(?i)(?:^|[^\p{L}\p{N}])(?:visa|thanh toán|thông tin thẻ|chi tiết thẻ|credit card|debit card|billing details|checkout|payment(?:s)?)(?:[^\p{L}\p{N}]|$)')
}

function Sample {
    $w=Get-TestBrowser
    $box=$w.Current.BoundingRectangle
    $o=@{hwnd=$w.Current.NativeWindowHandle;browserMode=$mode;inPrivate=($mode -ceq 'private');left=$box.Left;top=$box.Top;width=$box.Width;height=$box.Height}
    $doc=$w.FindFirst('Descendants',(Is $A::ControlTypeProperty $CT::Document))
    $v=$null
    if($doc -and $doc.TryGetCurrentPattern([Windows.Automation.ValuePattern]::Pattern,[ref]$v)){
      $uri=$null
      if([uri]::TryCreate($v.Current.Value,[UriKind]::Absolute,[ref]$uri) -and $uri.Scheme -in 'http','https'){
        $o.site=$uri.Host;$o.path=$uri.AbsolutePath
        if ($uri.Host -in 'www.youtube.com','youtube.com' -and $uri.AbsolutePath -eq '/watch' -and $uri.Query -cmatch '(?:^|[?&])v=([a-zA-Z0-9_-]{11})(?:&|$)') { $o.publicVideoId=$Matches[1] }
        if ($uri.Host -in 'www.youtube.com','youtube.com' -and $uri.AbsolutePath -cmatch '^/live/([a-zA-Z0-9_-]{11})/?$') { $o.publicVideoId=$Matches[1] }
      }
    }
    if(Test-BillingSurface $o.site $o.path $w.Current.Name){throw 'STOP_PAYMENT'}
    # Independent, read-only UIA. No activating, focus, input, navigation or media API.
    if($o.browserMode -cne $identity.browserMode){throw 'MODE_MISMATCH'}
    if($o.publicVideoId){
      $o.paperAirplane=($w.Current.Name -match '(?i)paper.{0,30}(?:aero|air)?plane|máy bay giấy|airplane.{0,18}paper|avion en papier|paper.{0,10}jet')
      $o.likeVisible=$false
      $o.loginDialog=$false
      try{
        $o.range=@()
        $o.playButton=$false;$o.pauseButton=$false;$o.signIn=$false;$o.likePrompt=$false
        $o.adPossible=$false;$o.seekBar=$false
        $o.lesson=($w.Current.Name -match '(?i)Blender|paper (plane|airplane)|máy bay giấy|origami|paper crane')
        $o.beginner=($w.Current.Name -match '(?i)beginner|tutorial|hướng dẫn|for everyone|for dummies|người mới')
        foreach($sl in $doc.FindAll('Descendants',(Is $A::ControlTypeProperty $CT::Slider))){
          if($sl.Current.IsPassword -or $sl.Current.IsOffscreen -or -not $sl.Current.IsEnabled){continue}
          $progress=$sl.Current.Name -match '(?i)seek|progress|tua|tiến trình|thời gian|timeline|thanh trượt|tìm kiếm'
          $r=$null
          if($sl.TryGetCurrentPattern([Windows.Automation.RangeValuePattern]::Pattern,[ref]$r)){
            $cur=$r.Current
            if($cur.Minimum -eq 0 -and $cur.Maximum -lt 14400 -and ($progress -or $cur.Maximum -gt 100)){
              $o.range+=@(@{value=[math]::Round($cur.Value,3);max=[math]::Round($cur.Maximum,3);named=$progress})
              if($progress){$o.seekBar=$true}
            }
          }
        }
        $bt=[Windows.Automation.OrCondition]::new((Is $A::ControlTypeProperty $CT::Button),(Is $A::ControlTypeProperty $CT::Hyperlink))
        $ctrl=$doc.FindAll('Descendants',$bt)
        foreach($btn in $ctrl){
          $n=$btn.Current.Name
          if(-not $n -or $n.Length -gt 150){continue}
          if($n -match '^(Play|Pause|Phát|Tạm dừng)(\s*\([kK]\))?$' -and -not $btn.Current.IsOffscreen){
            if($n -match '^(Pause|Tạm dừng)'){$o.pauseButton=$true}else{$o.playButton=$true}
          }
          if($n -match '(?i)^(?:I like this|Like this|Like(?:\s|$)|Thích(?:\s|$)|Tôi thích|thích video)' -and -not $btn.Current.IsOffscreen){$o.likeVisible=$true}
          if($n -match '^(Sign in|Đăng nhập)$' -and -not $btn.Current.IsOffscreen){$o.signIn=$true}
          if($n -match '(?i)Sign in to like|đăng nhập để thích|đăng nhập để đánh giá'){$o.likePrompt=$true}
          if($n -match '(?i)skip ad|bỏ qua quảng cáo|truy cập nhà quảng cáo|visit advertiser'){$o.adPossible=$true}
        }
        if($o.range.Count -eq 0 -or $env:NEXA_TRIAL_LIKE -eq '1'){
          $o.numbers=@()
          foreach($t in $doc.FindAll('Descendants',(Is $A::ControlTypeProperty $CT::Text))){
            $n=$t.Current.Name
            if($n -and $n.Length -lt 80 -and $n -match '^(?:[0-9]{1,2}:)?[0-9]{1,2}:[0-9]{2}(?:\s*/\s*(?:[0-9]{1,2}:)?[0-9]{1,2}:[0-9]{2})?$' -and -not $t.Current.IsOffscreen -and $o.numbers.Count -lt 6){$o.numbers+=@($n)}
            if($n -and -not $t.Current.IsOffscreen -and $n.Length -le 180 -and $n -match '(?i)like this video\?|sign in to (?:like|make your opinion count)|đăng nhập để (?:thích|đánh giá|nêu ý kiến)|bạn thích video này'){$o.loginDialog=$true}
            if($n -and $n.Length -lt 150 -and $n -match '(?i)sign in to like|đăng nhập để thích|đăng nhập để đánh giá|Like this video\?|Bạn thích video này'){$o.likePrompt=$true}
          }
        }
      }catch{$o.readMedia='UNKNOWN';$o.readLine=$_.InvocationInfo.ScriptLineNumber}
      $o.readTick=[int]([Environment]::TickCount / 100)
    }
    if($o.site -in 'python.org','www.python.org','docs.python.org' -and $o.path -match '^/(?:$|downloads/|(?:release/)?[0-9.]+/whatsnew/)'){
      $o.versionMarks=@();$o.dates=@();$o.changeMarks=@();$o.stableHeading=$false
      try{
        $types=[Windows.Automation.OrCondition]::new((Is $A::ControlTypeProperty $CT::Text),(Is $A::ControlTypeProperty $CT::Hyperlink))
        foreach($el in $doc.FindAll('Descendants',$types)){
          if($el.Current.IsPassword -or $el.Current.IsOffscreen){continue}
          $n=$el.Current.Name
          if(!$n -or $n.Length -gt 300){continue}
          if($n -match '(?i)latest python 3 release|list of active python releases|stable releases|latest python release|latest version|specific release'){$o.stableHeading=$true}
          foreach($m in [regex]::Matches($n,'(?i)(?:Python )?\b3\.[0-9]{1,2}\.[0-9]{1,3}(?:(?:a|b|rc)[0-9]{1,2})?\b')){
            if($o.versionMarks.Count -lt 15 -and $m.Value -notin $o.versionMarks){$o.versionMarks+=@($m.Value)}
          }
          foreach($m in [regex]::Matches($n,'(?i)(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z.]{0,7}\s+[0-9]{1,2},\s+20[12][0-9]|20[12][0-9]-[01][0-9]-[0-3][0-9]')){
            if($o.dates.Count -lt 15 -and $m.Value -notin $o.dates){$o.dates+=@($m.Value)}
          }
          foreach($m in [regex]::Matches($n,'(?i)(?:(?:security |bug|build |regression )?fix(?:es|ed)?|bug [a-z]+|(?:GH|CVE)-[0-9-]+|PEP [0-9]+|interpreter|library|asyncio|ssl|zipfile|free.threaded|performance|exception|memory|annotation|change.?log|prevent|installer|improvement|release date|maintenance|[0-9]+ (?:changes|bugs|issues))')){
            if($o.changeMarks.Count -lt 18 -and $m.Value -notin $o.changeMarks){$o.changeMarks+=@($m.Value)}
          }
          if($o.versionMarks.Count -gt 12 -and $o.dates.Count -gt 10){break}
        }
      }catch{$o.readVersions='UNKNOWN'}
    }
    if ($o.site -in 'www.louvre.fr','louvre.fr','parisjetaime.com','www.parisjetaime.com') {
      $o.week=@()
      try{
        foreach($label in $doc.FindAll('Descendants',(Is $A::ControlTypeProperty $CT::Text))){
          $n=$label.Current.Name
          if($n -and $n.Length -le 230 -and $n -match '(?i)(Monday|Tuesday|lundi|mardi|closed|fermé|dernier accès|last (entry|admission)|[0-9](?:h| am| pm| a\.m\.| p\.m\.|:[0-9]{2}))' -and -not $label.Current.IsOffscreen -and $o.week.Count -lt 12) {
            $marks=[regex]::Matches($n,'(?i)Monday|Tuesday|lundi|mardi|closed|fermé|dernier accès|last (?:entry|admission)|[0-9]{1,2}(?:[.:h][0-9]{2})?\s*(?:h|[ap]\.?m\.?)')
            if($marks.Count -gt 0){$o.week+=@(($marks.Value -join ' '))}
          }
        }
      }catch{$o.hours='UNKNOWN'}
    }
    if($o.publicVideoId -and $doc) {
      $o.bowlineTitle=$w.Current.Name -match '(?i)\bbowline(?:s)?\b|nút (?:thắt )?ghế đơn'
      $o.topicByTitle=$w.Current.Name -match '(?i)((one|1)[- ]?point[- ]perspective|phối cảnh (?:một|1) điểm tụ|perspectiv[ae] (?:à |a )?(?:un|1) (?:point|punto))'
      $o.chapterPanel=$false
      $o.visibleTimes=@()
      $o.creatorHints=@()
      $o.subtitleState=@()
      $o.languages=@()
      try {
        foreach($btn in $ctrl) {
          if($btn.Current.IsOffscreen -or $btn.Current.IsPassword -or $btn.Current.BoundingRectangle.IsEmpty){continue}
          $name=$btn.Current.Name
          if(!$name -or $name.Length -gt 170){continue}
          if($name -match '(?i)chapters?|các chương|chương [0-9]|xem chương|phân đoạn'){$o.chapterPanel=$true}
          $duration=[regex]::Match($name,'(?<!\d)(?:\d{1,2}:)?\d{1,2}:\d\d(?!\d)')
          if($duration.Success -and $o.visibleTimes.Count -lt 12){
            $o.visibleTimes+=@(@{t=$duration.Value;kind=$btn.Current.ControlType.ProgrammaticName;visible=$true})
          }
          if($btn.Current.ControlType -eq $CT::Hyperlink -and $o.creatorHints.Count -lt 6){
            $cv=$null
            if($btn.TryGetCurrentPattern([Windows.Automation.ValuePattern]::Pattern,[ref]$cv) -and $cv.Current.Value -cmatch '^https://(?:www[.])?youtube[.]com/(@[A-Za-z0-9_.-]{2,40}|channel/[A-Za-z0-9_-]{20,36})/?$'){
              $handle=$Matches[1]
              $pos=$btn.Current.BoundingRectangle
              $o.creatorHints+=@(@{channelPath=$handle;left=[int]$pos.Left;top=[int]$pos.Top;visible=$true})
            }
          }
          if($name -match '(?i)^(?:(?:closed )?captions|subtitles|phụ đề)(?:[\s,/(]|$)'){
            $toggle=$btn.GetCurrentPropertyValue([Windows.Automation.TogglePattern]::ToggleStateProperty,$true)
            $state=if($toggle -is [Windows.Automation.ToggleState]){$toggle.ToString()}else{'UNKNOWN'}
            $hasEnglish=($name -match '(?i)English|Tiếng Anh')
            if($o.subtitleState.Count -lt 5){$o.subtitleState+=@(@{state=$state;englishOnLabel=$hasEnglish})}
          }
          if($name -match '(?i)(?:\bskip ads?\b|ad[ ]+[0-9]+ of [0-9]+|bỏ qua quảng cáo|truy cập nhà quảng cáo|visit advertiser)'){$o.adPossible=$true}
        }
        $choices=[Windows.Automation.OrCondition]::new((Is $A::ControlTypeProperty $CT::MenuItem),(Is $A::ControlTypeProperty $CT::RadioButton),(Is $A::ControlTypeProperty $CT::ListItem))
        foreach($choice in $doc.FindAll('Descendants',$choices)){
          if($choice.Current.IsPassword -or $choice.Current.IsOffscreen -or $choice.Current.BoundingRectangle.IsEmpty){continue}
          $label=$choice.Current.Name
          if(!$label -or $label.Length -gt 95 -or $label -notmatch '(?i)^(?:english|tiếng anh|off|tắt)(\s|\(|$)'){continue}
          $kind=if($label -match '(?i)^(english|tiếng anh)'){'EN'}else{'OFF'}
          $selection=$choice.GetCurrentPropertyValue([Windows.Automation.SelectionItemPattern]::IsSelectedProperty,$true)
          $state=if($selection -is [bool]){$selection.ToString()}else{'UNKNOWN'}
          $toggle=$choice.GetCurrentPropertyValue([Windows.Automation.TogglePattern]::ToggleStateProperty,$true)
          $check=if($toggle -is [Windows.Automation.ToggleState]){$toggle.ToString()}else{'UNKNOWN'}
          if($o.languages.Count -lt 5){$o.languages+=@(@{language=$kind;selected=$state;toggle=$check})}
        }
      }catch{$o.captionRead='INCOMPLETE'}
    }
    if($o.publicVideoId){
      $o.craneTitle=$w.Current.Name -match '(?i)(crane|hạc|hạc giấy|tsuru)'
      $o.foldTitle=$w.Current.Name -match '(?i)(origami|fold|gấp|paper|giấy)'
    }
    if($doc -and $o.site -in 'raspberrypi.com','www.raspberrypi.com'){
      $o.deviceEvidence=@()
      $o.modelInTitle=@([regex]::Matches($w.Current.Name,'(?i)Raspberry\s+Pi\s+[45](?:\s+Model\s+B)?')|ForEach-Object {$_.Value})
      try {
        $kind=[Windows.Automation.OrCondition]::new((Is $A::ControlTypeProperty $CT::Text),(Is $A::ControlTypeProperty $CT::Hyperlink))
        foreach($node in $doc.FindAll('Descendants',$kind)){
          if($node.Current.IsPassword -or $node.Current.IsOffscreen -or $node.Current.BoundingRectangle.IsEmpty){continue}
          $name=$node.Current.Name
          if(!$name -or $name.Length -gt 1200 -or $name -notmatch '(?i)Pi\s+[45]|USB|ports?|power|PoE|nguồn|[0-9]\s?[AVW]\b|specifications?|giỏ hàng|basket|shopping cart'){continue}
          $tokens=[regex]::Matches($name,'(?i)(?:Pi\s+[45](?:\s+Model B)?|USB(?:[ -]?(?:C|[0-9][.][0-9]))?|[0-9]+(?:[,.][0-9]+)?(?:\s?[AVW]\b)?|PoE[+]?|[×x]|cổng|nguồn|power|ports?|specifications?|giỏ hàng|basket|shopping cart)')
          if($tokens.Count -gt 0){$o.deviceEvidence+=@(($tokens.Value -join ' '))}
          if($o.deviceEvidence.Count -ge 25){break}
        }
      }catch{$o.deviceEvidenceState='UNKNOWN'}
    }
    if($trial.case -eq 'I08' -and $doc -and $o.site -in 'www.gutenberg.org','gutenberg.org'){
      try{
        $o.book=Read-VisibleBook $doc
        if($v.Current.Value -cne $uri.OriginalString){
          $o.Remove('book')
          $o.bookState='CHANGED'
        }
      }catch{$o.Remove('book');$o.bookState='UNKNOWN'}
    }
    if($doc -and $o.site -in 'mozilla.org','www.mozilla.org','support.mozilla.org'){
      $o.evidence=@()
      $o.subjectInTitle=$w.Current.Name -match '(?i)(Reader View|chế độ đọc|trình đọc)'
      try{
        $kind=[Windows.Automation.OrCondition]::new((Is $A::ControlTypeProperty $CT::Text),(Is $A::ControlTypeProperty $CT::Hyperlink))
        foreach($node in $doc.FindAll('Descendants',$kind)){
          if($node.Current.IsPassword -or $node.Current.IsOffscreen -or $node.Current.BoundingRectangle.IsEmpty){continue}
          $name=$node.Current.Name
          if(!$name -or $name.Length -gt 3800){continue}
          $tokens=[regex]::Matches($name,'(?i)\b(?:Firefox|Reader View|chế độ đọc|trình đọc|biểu tượng|thanh địa chỉ|trang web|bài viết|có sẵn|không phải|hỗ trợ|không hiện|nếu|chỉ khi|desktop|máy tính|mobile|Android|iOS|website|articles?|does.not|not all|pages?|available|support(?:ed)?|icons?|address bar|appears?|if|only|F9)\b')
          if($tokens.Count -gt 0){$o.evidence+=@(($tokens.Value -join ' '))}
          if($o.evidence.Count -ge 24){break}
        }
      }catch{$o.evidenceState='UNKNOWN'}
    }
    if($doc -and $o.site -in 'britishmuseum.org','www.britishmuseum.org','britannica.com','www.britannica.com'){
      $o.evidence=@()
      $o.subjectInTitle=$w.Current.Name -match '(?i)Rosetta[ -]Stone'
      try{
        $kind=[Windows.Automation.OrCondition]::new((Is $A::ControlTypeProperty $CT::Text),(Is $A::ControlTypeProperty $CT::Hyperlink))
        foreach($node in $doc.FindAll('Descendants',$kind)){
          if($node.Current.IsPassword -or $node.Current.IsOffscreen -or $node.Current.BoundingRectangle.IsEmpty){continue}
          $name=$node.Current.Name
          if(!$name -or $name.Length -gt 3800){continue}
          $tokens=[regex]::Matches($name,'(?i)\b(?:[12]\d{3}|Rosetta(?:[ -]Stone)?|Rash[iī]d|El.Rash[iī]d|fort[ -]\p{L}{1,20}|Nile|delta|Alexandria|Egypt(?:ian)?|hieroglyphs?|hieroglyphic(?:s)?|demotic|Greek|languages?|characters?|scripts?|writings?|discover(?:y|ed)|found|unearthed|excavat(?:ion|ed)|trilingual|French|soldiers?)\b')
          if($tokens.Count -gt 0){$o.evidence+=@(($tokens.Value -join ' '))}
          if($o.evidence.Count -ge 24){break}
        }
      }catch{$o.evidenceState='UNKNOWN'}
    }
    if($doc -and $o.site -in 'iana.org','www.iana.org','rfc-editor.org','www.rfc-editor.org'){
      $o.evidence=@()
      try{
        $kind=[Windows.Automation.OrCondition]::new((Is $A::ControlTypeProperty $CT::Text),(Is $A::ControlTypeProperty $CT::Hyperlink))
        foreach($node in $doc.FindAll('Descendants',$kind)){
          if($node.Current.IsPassword -or $node.Current.IsOffscreen -or $node.Current.BoundingRectangle.IsEmpty){continue}
          $name=$node.Current.Name
          if(!$name -or $name.Length -gt 3800){continue}
          $tokens=[regex]::Matches($name,'(?i)(?:\bRFC[ -]?\d{3,5}\b|\bexample[.](?:com|org|net)\b|(?:section|§) ?\d+(?:[.]\d+)?|\b\d+[.]\s+(?:reserved|example|second|domain)|reserved|documentation|examples?|second.level domain|illustrative)')
          if($tokens.Count -gt 0){$o.evidence+=@(($tokens.Value -join ' '))}
          if($o.evidence.Count -ge 24){break}
        }
      }catch{$o.evidenceState='UNKNOWN'}
    }
    if($doc -and $o.site -match '(^|[.])(nobelprize|wikipedia)[.]org$'){
      $o.evidence=@()
      try{
        $factTypes=[Windows.Automation.OrCondition]::new((Is $A::ControlTypeProperty $CT::Text),(Is $A::ControlTypeProperty $CT::Hyperlink))
        foreach($el in $doc.FindAll('Descendants',$factTypes)){
          if($el.Current.IsPassword -or $el.Current.IsOffscreen -or $el.Current.BoundingRectangle.IsEmpty){continue}
          $n=$el.Current.Name
          if(!$n -or $n.Length -gt 1800){continue}
          $fv=[regex]::Matches($n,'(?i)\b(?:2020|physics|Penrose|Genzel|Ghez|black holes?|gravitational|galax[a-z]+|milky way|relativity|compact object|supermassive|one half|one quarter|other half|jointly|half|quarter|[12] ?/ ?[24])\b|50 ?%|25 ?%|½|¼')
          if($fv.Count -gt 0 -and $o.evidence.Count -lt 45){$o.evidence+=@(($fv.Value -join ' '))}
        }
      }catch{$o.readFacts='UNKNOWN'}
    }
    $null=Get-TestBrowser
    $o
}

if($Case -in 'CheckPrivate','CheckRegular'){
    try {
        Assert-TestBrowser
        "VERIFIED_$($mode.ToUpperInvariant())_WINDOW"
        exit 0
    }catch{
        $code=$_.Exception.Message
        if($code -notmatch '^[A-Z_]{3,64}$'){$code='UIA_OBSERVER_ERROR'}
        "$($mode.ToUpperInvariant())_CHECK_ERROR=$code"
        exit 2
    }
}
try {
    $before=@(Sample)
    if($before.Count -ne 1 -or $before[0].site){throw 'EXPECTED_BLANK_WINDOW'}
    Write-Observation @{event='BEFORE';sample=$before}
    $script:verifiedHwnd=$before[0].hwnd
    Submit-OrbGoal
    $script:observingSubmittedGoal=$true
    $clock=[Diagnostics.Stopwatch]::StartNew()
    $last=''
    $sequence=0
    while($clock.Elapsed.TotalSeconds -lt $MaxSeconds -and -not(Test-Path -LiteralPath $Done)){
        if(Test-Path -LiteralPath "$L/runtime/stop.request"){throw 'TRIAL_STOPPED'}
        $sequence++
        $timer=[Diagnostics.Stopwatch]::StartNew()
        $s=@(Sample)
        if($s.Count -ne 1 -or $s[0].browserMode -cne $mode -or $s[0].inPrivate -ne ($mode -ceq 'private') -or $s[0].hwnd -ne $script:verifiedHwnd){throw 'SCOPE_LOST'}
        $k=ConvertTo-Json -InputObject $s -Depth 5 -Compress
        if($k -cne $last){
            $last=$k
            Write-Observation @{event='SAMPLE';sample=$s;ordinal=$sequence;ms=$timer.ElapsedMilliseconds}
        }else{
            Write-Observation @{event='SAME_SAMPLE';ordinal=$sequence;ms=$timer.ElapsedMilliseconds}
        }
        if($s[0].publicVideoId){Start-Sleep -Milliseconds 475}else{Start-Sleep -Milliseconds 1000}
    }
    Write-Observation @{event='FINAL';sample=@(Sample);samples=$sequence}
}catch{
    $reason=$_.Exception.Message
    if($reason -cnotmatch '^[A-Z_0-9]{3,70}$'){$reason='OBSERVER_ERROR'}
    $fault=Get-ObserverFault $_.Exception
    Write-Observation @{event='DRIVER_ERROR';reason=$reason;line=$_.InvocationInfo.ScriptLineNumber;kind=$fault.kind;hresult=$fault.hresult}
    [IO.File]::WriteAllText("$L/runtime/stop.request",'')
    exit 1
}
