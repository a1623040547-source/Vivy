from pathlib import Path
p=next(Path('gitdeps').glob('*/mxc-*/src/mxc-sdk/src/core/mxc_engine/dispatch.rs'))
s=p.read_text()
assert s.count("ensure_host_supported()?")>=3
call="    crate::mxc_engine::run::log_policy_hash(request, logger);"
guard='    #[cfg(not(target_os = "android"))]\n'
if guard+call not in s:
 assert s.count(call)==3
 p.write_text(s.replace(call,guard+call))
