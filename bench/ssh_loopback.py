import os,subprocess as sp,tempfile,socket,pwd,pathlib,time
p=pathlib.Path
sdk='/Applications/Android Studio.app/Contents/'
jar=str(p(os.environ['JSCH_JAR']).resolve())
root=p(__file__).resolve().parents[1]
jdk=sdk+'jbr/Contents/Home/bin/'
user=pwd.getpwuid(os.getuid()).pw_name
with tempfile.TemporaryDirectory() as tmp:
 os.chdir(tmp)
 p("selected workspace").mkdir()
 env={'HOME':tmp,'PATH':'/usr/bin:/bin:/usr/sbin','LANG':'C'}
 def run(*argv):sp.run(argv,env=env,check=True,timeout=12)
 run(jdk+'javac','-cp',jar,'-d',tmp,str(root/'android/bridge/SshTransport.java'),str(root/'bench/SshTransportTest.java'))
 run('/usr/bin/ssh-keygen','-q','-N','','-t','rsa','-b','2048','-m','PKCS8','-f','client')
 run('/usr/bin/openssl','rsa','-in','client','-pubout','-outform','DER','-out','client.der')
 for key in ['host']:
  run('/usr/bin/ssh-keygen','-q','-N','','-t','ecdsa','-b','256','-m','PEM','-f',key)
 run('/usr/bin/ssh-keygen','-lf','host.pub')
 with socket.socket() as sock:
  sock.bind(('127.0.0.1',0)); port=sock.getsockname()[1]
 p('sshd_config').write_text(f"""Port {port}
ListenAddress 127.0.0.1
AllowUsers {user}
HostKey {tmp}/host
PidFile {tmp}/pid
# The disposable 0700 test directory may have a group-writable volume root.
StrictModes no
AuthorizedKeysFile {tmp}/client.pub
PasswordAuthentication no
KbdInteractiveAuthentication no
AuthenticationMethods publickey
PermitUserRC no
PermitTTY no
DisableForwarding yes
Subsystem sftp internal-sftp
""")
 proc=sp.Popen(['/usr/sbin/sshd','-De','-f',tmp+'/sshd_config'],env=env)
 try:
  time.sleep(.3)
  assert proc.poll() is None
  pin=sp.check_output(['/usr/bin/ssh-keygen','-lf','host.pub'],text=True).split()[1]
  run(jdk+'java','-Djdk.util.jar.enableMultiRelease=false','-cp',tmp+':'+jar,
      'app.vivy.android.SshTransportTest',tmp,user,str(port),pin)
 finally:
  proc.terminate();proc.wait(timeout=3)
