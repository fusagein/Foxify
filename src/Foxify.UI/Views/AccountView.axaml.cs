// Foxify — a client for the Firefox VPN network.
// Copyright (C) 2026 fusagein
//
// This program is free software: you can redistribute it and/or modify it under the
// terms of the GNU General Public License as published by the Free Software Foundation,
// either version 3 of the License, or (at your option) any later version.
//
// This program is distributed in the hope that it will be useful, but WITHOUT ANY
// WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
// PARTICULAR PURPOSE. See the GNU General Public License for more details.
//
// You should have received a copy of the GNU General Public License along with this
// program. If not, see <https://www.gnu.org/licenses/>.

using System;
using System.Diagnostics;
using System.Threading.Tasks;
using Avalonia.Controls;
using Avalonia.Interactivity;
using Foxify.UI.ViewModels;

namespace Foxify.UI.Views;

public partial class AccountView : UserControl
{
    public AccountView()
    {
        InitializeComponent();
        _ready = true;
        AttachedToVisualTree += (_, _) => Sync();
    }


    private bool _ready;

    private MainViewModel? Vm => DataContext as MainViewModel;

    protected override void OnDataContextChanged(EventArgs e)
    {
        base.OnDataContextChanged(e);
        Sync();
    }

    private void Sync()
    {
        if (!_ready) return;
        if (Vm is not { } vm) return;
        var signedIn = vm.SignedIn;
        SignedPanel.IsVisible = signedIn;
        SignInPanel.IsVisible = !signedIn;
        EmailText.Text = vm.AccountEmail;
        Initial.Text = vm.AccountInitial;
        PlanText.Text = vm.PlanLabel;
    }

    private void ShowError(string message)
    {
        ErrorPanel.IsVisible = message.Length > 0;
        ErrorText.Text = message;
    }

    private void Busy(bool busy, string label)
    {
        SignInButton.IsEnabled = !busy;
        VerifyButton.IsEnabled = !busy;
        SignInLabel.Text = busy ? label : "Sign in";
    }

    private async void OnSignIn(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        ShowError("");
        var email = (EmailBox.Text ?? "").Trim();
        var password = PasswordBox.Text ?? "";
        if (email.Length == 0 || password.Length == 0)
        {
            ShowError("Enter both your e-mail address and password.");
            return;
        }

        Busy(true, "Signing in…");
        try
        {
            var problem = await vm.Engine.SignInAsync(email, password);
            if (problem is null)
            {
                PasswordBox.Text = "";
                vm.Publish();
                Sync();
                return;
            }

            ShowError(problem);
            var needsCode = vm.Engine.VerificationMethod.Length > 0 && problem.Contains("code", StringComparison.OrdinalIgnoreCase);
            CodePanel.IsVisible = needsCode;
            VerifyButton.IsVisible = needsCode;
            CodeHint.Text = vm.Engine.VerificationMethod == "totp"
                ? "Enter the 6-digit code from your authenticator app."
                : "Firefox sent a confirmation code to your e-mail. Enter it here.";
        }
        catch (Exception ex)
        {
            ShowError(ex.Message);
        }
        finally { Busy(false, "Sign in"); }
    }

    private async void OnVerify(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        var code = (CodeBox.Text ?? "").Trim();
        if (code.Length < 4) { ShowError("Enter the code exactly as Mozilla sent it."); return; }

        Busy(true, "Verifying…");
        try
        {
            var problem = await vm.Engine.VerifyAsync(code);
            if (problem is null)
            {
                CodePanel.IsVisible = false;
                VerifyButton.IsVisible = false;
                CodeBox.Text = "";
                vm.Publish();
                Sync();
            }
            else ShowError(problem);
        }
        catch (Exception ex) { ShowError(ex.Message); }
        finally { Busy(false, "Sign in"); }
    }

    private void OnSignOut(object? sender, RoutedEventArgs e)
    {
        if (Vm is not { } vm) return;
        vm.Engine.Logout();
        vm.Publish();
        Sync();
        ShowError("");
    }

    private void OnCreateAccount(object? sender, RoutedEventArgs e)
    {
        try { Process.Start(new ProcessStartInfo("https://accounts.firefox.com/signup") { UseShellExecute = true }); }
        catch { }
    }
}
