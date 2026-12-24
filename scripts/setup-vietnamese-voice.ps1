$ErrorActionPreference='Stop'
$dir=Join-Path $PSScriptRoot '../.local/voice-models'
New-Item -ItemType Directory -Force $dir|Out-Null
function Get-VerifiedVoiceFile($url,$hash) {
    $file=Join-Path $dir ($url.Split('/')[-1])
    if(!(Test-Path $file)){Invoke-WebRequest $url -OutFile $file}
    if((Get-FileHash $file -Algorithm SHA256).Hash -ne $hash){throw "Voice SHA-256 mismatch"}
    return $file
}
# VAIS1000 dataset CC BY 4.0, Piper voice by Michael Hansen.
# https://huggingface.co/rhasspy/piper-voices/blob/main/vi/vi_VN/vais1000/medium/MODEL_CARD
$model='vits-piper-vi_VN-vais1000-medium-int8'
$base='https://github.com/k2-fsa/sherpa-onnx/releases/download'
$archive=Get-VerifiedVoiceFile "$base/tts-models/$model.tar.bz2" '60e8b82a27cfb9bfa527f5789f0879d02ec73a7397659973b937c823c326d5dd'
if(!(Test-Path "$dir/$model")){
    tar -xf $archive -C $dir
    if($LASTEXITCODE){throw 'Voice extraction failed'}
}
# Only the server uses 1.12.40 with built-in Piper phonemization. KWS remains on 2.0.1.
$deps=@{
 'sherpa-onnx'='01135e584332a64e16ee2e23bfef5bd12e976618003e9002d793170b55fc570b'
 'sherpa-onnx-native-lib-win-x64'='8735f836abd4c34b4191b2d8ed4775e911b35018dd21e72900e1c311b0ca4001'
}
foreach($name in $deps.Keys){
    $file=Get-VerifiedVoiceFile "$base/v1.12.40/$name-v1.12.40.jar" $deps[$name]
    $id=if($name -eq 'sherpa-onnx'){'sherpa-onnx-jvm'}else{$name}
    & "$PSScriptRoot/../mvnw.cmd" -N -B -ntp org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file "-Dfile=$file" "-DgroupId=com.k2fsa.sherpa.onnx" "-DartifactId=$id" "-Dversion=1.12.40" "-Dpackaging=jar" "-DgeneratePom=true"
    if($LASTEXITCODE){throw 'Could not prepare Maven dependency'}
}
